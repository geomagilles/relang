# OpenAPI Action Family

*Generated typed clients from OpenAPI specifications*

---

## Overview

The `openapi` family generates typed clients from OpenAPI (Swagger) specifications at compile time.

### Scope

- Full type safety from spec
- Named operations become methods
- Request/response types generated
- Validation based on spec constraints

This guide follows the [action contract](relang-actions-proposal.md). Plain text blocks describe built-in interfaces and generated bindings. ReLang blocks are source fragments. A runtime timeout or effective cancellation can produce `ActionTimedOut` or `ActionCanceled` once any [delivery uncertainty](relang-actions-proposal.md#91-resume-semantics) has cleared. A timer winning an `or` race returns a `Timestamp` without canceling the action. The action may still be queued or running. Keep the handle to request cancellation with `cancel()`. The action can still succeed after that request. If both branches fail, handle `OrFailed`.

---

## Error Types

```relang program
sealed type OpenApiError = ConnectionFailed | ValidationError | ApiError

type ConnectionFailed : OpenApiError {
    url: String
    message: String?
}

type ValidationError : OpenApiError {
    field: String
    message: String
    value: Json?
}

type ApiError : OpenApiError {
    status: Int
    code: String?
    message: String?
    details: Json?
}
```

---

## Service Definition Pattern

OpenAPI specs generate typed action families.

### OpenAPI Specification Excerpt

```yaml
# petstore.yaml
openapi: 3.0.0
info:
  title: Petstore API
  version: 1.0.0
paths:
  /pets:
    get:
      operationId: listPets
      parameters:
        - name: limit
          in: query
          schema:
            type: integer
      responses:
        '200':
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/PetList'
    post:
      operationId: createPet
      requestBody:
        content:
          application/json:
            schema:
              $ref: '#/components/schemas/NewPet'
      responses:
        '201':
          content:
            application/json:
              schema:
                $ref: '#/components/schemas/Pet'
  /pets/{petId}:
    get:
      operationId: getPet
      parameters:
        - name: petId
          in: path
          required: true
          schema:
            type: string
```

### Generated ReLang Client

The binding accepts a trailing optional `OpenApiOptions` argument. The snippets below assume the generated operation names and schemas are in scope.

```text
// Auto-generated from petstore.yaml
action family petstore : openapi {
    errors: OpenApiError
    baseUrl: "https://api.petstore.com/v1"

    fn listPets(limit: Int?): *PetList
    fn createPet(body: NewPet): *Pet
    fn getPet(petId: String): *Pet
}
```

```relang program
type Pet {
    id: String
    name: String
    status: PetStatus
}

type NewPet {
    name: String
    status: PetStatus?
}

type PetList {
    pets: [Pet]
    nextCursor: String?
}

sealed type PetStatus = Available | Pending | Sold
type Available : PetStatus {}
type Pending : PetStatus {}
type Sold : PetStatus {}
```

---

## Core API

### Generated Client Usage

```relang statements
let pets = await petstore.listPets(limit: 10) catch return
let pet = await petstore.getPet(petId: "abc123") catch return
let newPet = await petstore.createPet(NewPet { name: "Fluffy" }) catch return
```

### Options Type

```relang program
type OpenApiOptions {
    baseUrl: String?
    headers: Json?
    auth: HttpAuth?
    output: HttpOutput?           // Content (default), Raw, or Response
    followRedirects: Bool?        // Default: true
}
```

The binding shares [HTTP output modes](action-http.md#response-types). Generated operations default to `Content` and decode the declared schema, such as `Pet`. Explicit `Raw` and `Response` select `Bytes` and `HttpResponse` respectively. The mode must be known at compile time.

```relang statements
// With options
let pet = await petstore.getPet(
    petId: "abc123",
    options: OpenApiOptions {
        auth: Bearer { token: apiToken }
    }
) catch return
```

---

## Project Configuration

### Multiple Specs

```yaml
# relang.yaml
openapi:
  petstore: "./specs/petstore.yaml"
  payments: "./specs/payments.yaml"
  inventory: "./specs/inventory.yaml"
```

### Usage

```relang statements
let pet = await petstore.getPet(petId) catch return
let charge = await payments.createCharge(amount: 1000) catch return
let stock = await inventory.checkStock(productId) catch return
```

---

## Usage Examples

### Simple Calls

```relang statements
let pets = await petstore.listPets(limit: 10) catch return

for pet in pets.pets {
    print("${pet.name}: ${pet.status}")
}
```

### Create Resource

```relang statements
let newPet = await petstore.createPet(NewPet {
    name: "Fluffy",
    status: Available {}
}) catch return

print("Created pet with id: ${newPet.id}")
```

### Error Handling

This operation treats an unexpected 404 as a protocol error. When a contract models a missing resource as an expected domain outcome, generate a result variant for that outcome. Keep transport and invalid-response errors on the `Failure` path.

```relang statements
match await petstore.getPet(petId: "unknown") {
    pet: Pet -> processPet(pet)
    f: Failure -> match f {
        t: ActionTimedOut -> reportTimeout(t.timeout)
        c: ActionCanceled -> reportCancellation(c.reason)
        af: ActionFailed -> match af.actionError {
            e: ApiError -> match e.status {
                404 -> petNotFound()
                403 -> accessDenied()
                _ -> serverError(e)
            }
            v: ValidationError -> badRequest(v.field, v.message)
            _ -> reportError(f)
        }
        _ -> reportError(f)
    }
}
```

### Parallel Calls

```relang statements
let (pet & owner & vaccinations) = await (
    petstore.getPet(petId: id) and
    petstore.getOwner(petId: id) and
    petstore.getVaccinations(petId: id)
) catch return
```

### Timeout Pattern (v0.1 Core)

```relang statements
let winner = await (petstore.getPet(petId: id) or timer(5s))
match winner {
    pet: Pet -> processPet(pet)
    ts: Timestamp -> timeoutExceeded()
    f: Failure -> handleFailure(f)
}
```

### Cross-Service Coordination

```relang statements
// Coordinate multiple OpenAPI services
let (pet & inventory & shipping) = await (
    petstore.getPet(petId: id) and
    inventory.checkStock(productId: petFoodId) and
    shipping.estimateDelivery(address: customerAddress)
) catch return
```

---

## Design Decisions

| Decision | Rationale |
|----------|-----------|
| Compile-time generation | Full type safety, IDE support, catch errors early |
| Operation IDs as method names | Natural API, matches spec convention |
| `ApiError` for unexpected non-2xx | Structured error body available |
| `ValidationError` separate | Client-side validation distinct from server errors |
| Spec-defined types generated | No manual type maintenance |

---

## Comparison with Serverless Workflow

| Feature | Serverless Workflow | ReLang |
|---------|---------------------|--------|
| Spec loading | `document.endpoint` (runtime) | Compile-time code generation |
| Operation call | `operationId` + `parameters` | Typed method with parameters |
| Authentication | `authentication` property | `auth` in options |
| Output modes | `output: raw/content/response` | Output modes (similar) |
| Redirect handling | `redirect: boolean` | `followRedirects` in options |

**Key difference**: ReLang uses compile-time code generation from OpenAPI spec, providing full type safety and IDE support. Serverless Workflow loads specs at runtime.

---

*End of OpenAPI action family*
