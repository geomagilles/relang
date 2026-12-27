# HTTP Action Family

*Request-response HTTP operations*

---

## Overview

The `http` family provides HTTP/1.1 and HTTP/2 request-response operations.

### Scope

- Request-response only
- No streaming (SSE, chunked, WebSocket)
- Full header and body control
- Authentication helpers

This guide follows the [action contract](relang-actions-proposal.md). Plain text blocks describe built-in interfaces and generated bindings. ReLang blocks are source fragments. A runtime timeout or effective cancellation can produce `ActionTimedOut` or `ActionCanceled` once any [delivery uncertainty](relang-actions-proposal.md#91-resume-semantics) has cleared. A timer winning an `or` race returns a `Timestamp` without canceling the action. The action may still be queued or running. Keep the handle to request cancellation with `cancel()`. The action can still succeed after that request. If both branches fail, handle `OrFailed`.

---

## Error Types

```relang program
sealed type HttpError = DnsFailure | ConnectionRefused | ConnectionReset | TlsError | HttpStatus | RequestTooLarge | ResponseTooLarge | InvalidResponse | ProtocolError

type DnsFailure : HttpError {
    host: String
    message: String?
}

type ConnectionRefused : HttpError {
    host: String
    port: Int
}

type ConnectionReset : HttpError {
    host: String
}

type TlsError : HttpError {
    host: String
    reason: String
}

type HttpStatus : HttpError {
    status: Int
    statusText: String              // e.g., "Not Found"
    body: Bytes?
    headers: Json                   // Multi-value headers preserved
}

type RequestTooLarge : HttpError {
    maxSize: Int
    actualSize: Int
}

type ResponseTooLarge : HttpError {
    maxSize: Int
    actualSize: Int?
}

type InvalidResponse : HttpError {
    message: String
    partialData: Bytes?
}

type ProtocolError : HttpError {
    protocol: String                // "HTTP/1.1" or "HTTP/2"
    code: String?                   // e.g., HTTP/2 error code
    message: String
}
```

The verb helpers treat non-2xx responses as `HttpStatus` errors, except for manual redirects. A binding that needs a status as data can use `http.request`. For instance, a [payment adapter](#post-with-status-as-data) can map a known decline response to a `Declined` value while leaving connection failures on the `Failure` path.

---

## Response Types

```relang program
type HttpResponse {
    status: Int
    statusText: String
    headers: Json                   // Case-insensitive keys, values are strings or arrays
    body: Bytes
}
```

The response helpers are built-in operations on an `HttpResponse` value. Each call reads the captured response locally.

```text
resp.text() -> String
resp.json() -> Json?
resp.header(name: String) -> String?
resp.headerAll(name: String) -> [String]?
resp.etag() -> String?
resp.lastModified() -> Timestamp?
resp.cacheControl() -> CacheDirectives?
```

`json()` returns `none` for an invalid JSON body. Use the resulting `Json` for explicit conversion to an application type. Header names are case-insensitive. `header` returns the first value and `headerAll` preserves multiple values.

The signatures below describe the default `Response` mode. The binding selects the result type at compile time when an output mode is specified. The `Content` mode expects JSON and reports `InvalidResponse` if decoding fails.

| Mode | Success type | Use case |
|------|--------------|----------|
| `Response` | `HttpResponse` | Headers, status and body (default) |
| `Content` | `Json` | Parsed JSON response |
| `Raw` | `Bytes` | Binary data |

---

## Core API

### Basic Requests

```text
// Safe methods (no body by default)
http.get(url: String): *HttpResponse
http.get(url: String, options: HttpOptions): *HttpResponse

http.head(url: String): *HttpResponse
http.head(url: String, options: HttpOptions): *HttpResponse

http.options(url: String): *HttpResponse
http.options(url: String, options: HttpOptions): *HttpResponse

// Methods with body
http.post(url: String, body: HttpBody): *HttpResponse
http.post(url: String, body: HttpBody, options: HttpOptions): *HttpResponse

http.put(url: String, body: HttpBody): *HttpResponse
http.put(url: String, body: HttpBody, options: HttpOptions): *HttpResponse

http.patch(url: String, body: HttpBody): *HttpResponse
http.patch(url: String, body: HttpBody, options: HttpOptions): *HttpResponse

http.delete(url: String): *HttpResponse
http.delete(url: String, body: HttpBody, options: HttpOptions): *HttpResponse

// Generic requests return the final status as data in Response mode
http.request(method: HttpMethod, url: String, options: HttpOptions): *HttpResponse
http.request(method: HttpMethod, url: String, body: HttpBody, options: HttpOptions): *HttpResponse

HttpMethod constants: GET, HEAD, POST, PUT, DELETE, PATCH, OPTIONS
```

The three-argument form sends no body. The four-argument form encodes the supplied [HttpBody](#body-types) exactly as the verb helpers do. Both apply the configured redirect policy before handling the final response. An explicit `RedirectMode.Error` still rejects redirects. Otherwise, a final non-2xx status alone cannot cause a failure in either overload. Transport errors and decoding failures follow the usual failure rules. Use the default `Response` mode to inspect the status. The `Content` and `Raw` modes return only the decoded JSON or bytes.

### Options Type

```relang program
type HttpOptions {
    // Headers (case-insensitive keys)
    headers: Json?                  // { "Content-Type": "application/json", ... }

    // Content negotiation
    accept: String?                 // e.g., "application/json"
    acceptLanguage: String?         // e.g., "en-US,en;q=0.9"
    acceptEncoding: String?         // e.g., "gzip, deflate" (auto-managed by default)

    // URL
    query: Json?                    // { "page": "1", "limit": "10" }

    // Auth
    auth: HttpAuth?

    // Redirects (RFC 9110 §15.4)
    followRedirects: Bool?          // Default: true
    maxRedirects: Int?              // Default: 10
    redirectMode: RedirectMode?     // Default: Follow

    // Conditional requests (RFC 9110 §13)
    ifNoneMatch: String?            // ETag for cache validation
    ifModifiedSince: Timestamp?     // Date-based cache validation
    ifMatch: String?                // ETag for optimistic concurrency

    // Caching (RFC 9111)
    cacheMode: CacheMode?           // Default: Default

    // Output
    output: HttpOutput?             // Default: Response

    // Idempotency
    idempotencyKey: String?         // Requires provider support
}
```

The binding exports the following constants.

```text
HttpOutput: Raw, Content, Response
RedirectMode: Follow (follow redirects), Manual (return 3xx), Error (reject 3xx)
CacheMode: Default, NoStore, NoCache, ForceCache, OnlyCache
```

`NoStore` bypasses the cache entirely. `NoCache` revalidates entries, `ForceCache` accepts stale entries and `OnlyCache` requires a cached entry.

### Body Types

```relang program
sealed type HttpBody = JsonBody | Form | Multipart | Raw | Text | EmptyBody
type JsonBody : HttpBody { value: Json }
type Form : HttpBody { fields: Json }         // { "field1": "value1", ... }
type Multipart : HttpBody { parts: [Part] }
type Raw : HttpBody { data: Bytes, contentType: String }
type Text : HttpBody { data: String }
type EmptyBody : HttpBody {}

type Part {
    name: String
    filename: String?
    contentType: String?
    data: Bytes
}
```

### Authentication (RFC 7235)

```relang program
sealed type HttpAuth = Bearer | Basic | Digest | ApiKey | OAuth2 | Custom
type Bearer : HttpAuth { token: String }
type Basic : HttpAuth { username: String, password: String }
type Digest : HttpAuth { username: String, password: String }
type ApiKey : HttpAuth { header: String, value: String }
type OAuth2 : HttpAuth { token: String, tokenType: String? }
type Custom : HttpAuth { headers: Json }
```

### Content Negotiation (RFC 9110 §12)

Set `accept`, `acceptLanguage` and `acceptEncoding` on [HttpOptions](#options-type). These correspond to the request's `Accept`, `Accept-Language` and `Accept-Encoding` headers.

---

## Usage Examples

### Simple GET

```relang statements
let resp = await http.get("https://api.example.com/users") catch return
```

### GET with Headers and Auth

```relang statements
let resp = await http.get("https://api.example.com/users", HttpOptions {
    headers: { "Accept": "application/json" },
    auth: Bearer { token: apiToken }
}) catch return
```

### POST JSON

```relang statements
let resp = await http.post("https://api.example.com/users",
    JsonBody { value: { "name": "Alice", "email": "alice@example.com" } }
) catch return
```

### POST with status as data

Suppose a provider documents status 201 for a charge and 402 for a decline. This adapter sends a JSON body and handles both responses as data. It delegates other statuses to the provider-specific policy.

```relang statements
let body = JsonBody { value: { "orderId": orderId, "amount": amountInCents } }
let options = HttpOptions { idempotencyKey: "charge-${orderId}" }
match await http.request(HttpMethod.POST, url, body, options) {
    response: HttpResponse -> match response.status {
        201 -> recordCharge(response)
        402 -> recordDecline(response)
        _ -> handleUnexpectedStatus(response)
    }
    f: Failure -> handleFailure(f)
}
```

The example assumes one charge per order. A lost acknowledgement still requires [safe recovery](relang-actions-proposal.md#91-resume-semantics), even when the caller supplied a key.

### Parse JSON Response

```relang statements
match resp.json() {
    data: Json -> processJson(data)
    none -> invalidJson()
}
```

### Error Handling

```relang statements
match await http.get(url) {
    resp: HttpResponse -> process(resp)
    f: Failure -> match f {
        t: ActionTimedOut -> reportTimeout(t.timeout)
        c: ActionCanceled -> reportCancellation(c.reason)
        af: ActionFailed -> match af.actionError {
            s: HttpStatus -> match s.status {
                404 -> notFound()
                429 -> rateLimited()
                _ -> serverError(s.status)
            }
            _ -> reportError(f)
        }
        _ -> reportError(f)
    }
}
```

### Parallel Requests

```relang statements
let (users & orders & products) = await (
    http.get(usersUrl) and
    http.get(ordersUrl) and
    http.get(productsUrl)
) catch return
```

### Racing Endpoints

```relang statements
let data = await (
    http.get(primaryUrl) or
    http.get(fallbackUrl)
) catch return
```

### Timeout Pattern (v0.1 Core)

```relang statements
let winner = await (http.get(url) or timer(5s))
match winner {
    resp: HttpResponse -> process(resp)
    ts: Timestamp -> timeoutExceeded()
    f: Failure -> handleFailure(f)
}
```

### Idempotency Key

Reuse the same key and payload only for retries of one logical operation. Check the provider's scope and retention period before relying on deduplication, as described in [Actions §9](relang-actions-proposal.md#9-durability-of-action-results).

```relang statements
let resp = await http.post(url, body, HttpOptions {
    idempotencyKey: "order-${orderId}"
}) catch return
```

### Conditional Requests (Caching)

```relang statements
// Cache validation with ETag
let resp = await http.get(url, HttpOptions {
    ifNoneMatch: cachedEtag
})

match resp {
    r: HttpResponse -> updateCache(r)
    f: Failure -> match f {
        t: ActionTimedOut -> reportTimeout(t.timeout)
        c: ActionCanceled -> reportCancellation(c.reason)
        af: ActionFailed -> match af.actionError {
            s: HttpStatus -> if s.status == 304 { useCachedVersion() } else { handleError(f) }
            _ -> handleError(f)
        }
        _ -> handleError(f)
    }
}

// Optimistic concurrency with If-Match
let updated = await http.put(url, updatedData, HttpOptions {
    ifMatch: knownEtag
})

match updated {
    r: HttpResponse -> success()
    f: Failure -> match f {
        t: ActionTimedOut -> reportTimeout(t.timeout)
        c: ActionCanceled -> reportCancellation(c.reason)
        af: ActionFailed -> match af.actionError {
            s: HttpStatus -> if s.status == 412 { conflictDetected() } else { handleError(f) }
            _ -> handleError(f)
        }
        _ -> handleError(f)
    }
}
```

### OPTIONS Request (CORS)

```relang statements
// Check allowed methods
let resp = await http.options(url) catch return
let allowedMethods = resp.header("Allow")
```

---

## Design Decisions

| Decision | Rationale |
|----------|-----------|
| Verb helpers report `HttpStatus` | Handle unexpected response statuses on the failure path |
| `http.request` with or without a body | Inspect final statuses as data in `Response` mode |
| Structured `HttpBody` | Type-safe, serializable, no stringly-typed content-type |
| `HttpAuth` as explicit type | Keeps authentication parameters separate from ordinary headers |
| Output modes | Flexibility; choose detail level needed |
| No streaming | Orchestrator scope; streaming belongs in action executors |
| Case-insensitive headers | RFC 9110 compliance; prevents subtle bugs |
| Multi-value response headers | RFC 9110 compliance; Set-Cookie, etc. |
| Conditional request support | Efficient caching, optimistic concurrency |
| TRACE/CONNECT omitted | Security (TRACE), tunneling complexity (CONNECT) |

---

## RFC Compliance Notes

| RFC | Feature | Status |
|-----|---------|--------|
| RFC 9110 | HTTP Semantics | ✅ Methods, status codes, headers |
| RFC 9110 §5.1 | Case-insensitive headers | Case-insensitive response helpers |
| RFC 9110 §5.3 | Multi-value headers | `headerAll` returns `[String]?` |
| RFC 9110 §12 | Content negotiation | ✅ Accept options |
| RFC 9110 §13 | Conditional requests | ✅ If-None-Match, If-Match |
| RFC 9110 §15.4 | Redirects | ✅ RedirectMode constants |
| RFC 9111 | Caching | ✅ CacheMode constants |
| RFC 7235 | Authentication | ✅ HttpAuth types |

**Intentionally omitted:**
- TRACE method (security risk, rarely used)
- CONNECT method (tunneling, out of orchestrator scope)
- Streaming responses (SSE, chunked) — out of scope

---

## Comparison with Serverless Workflow

| Feature | Serverless Workflow | ReLang |
|---------|---------------------|--------|
| Method | `method` property | Verb helpers or a method argument to `http.request` |
| URL | `endpoint` | First argument for verbs, second for `http.request` |
| Headers | `headers` map | `headers` in options |
| Query params | `query` map | `query` in options |
| Body | `body` any | Typed `HttpBody` |
| Auth | `endpoint.authentication` | `auth` in options |
| Output modes | `output: raw/content/response` | `output: Raw/Content/Response` |
| Redirect | `redirect: boolean` | `followRedirects` in options |
| Non-2xx handling | Error by default | Error by default for verbs, final status as data with `http.request` |

---

*End of HTTP action family*
