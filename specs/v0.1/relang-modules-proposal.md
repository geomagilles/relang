# ReLang Modules

*Code Organization and Visibility*

---

## 1. Overview

ReLang uses a module system for organizing code into reusable units.

**Core principles:**
- One file = one module
- Public declarations by default and explicit re-exports
- Qualified imports
- No circular dependencies

---

## 2. Module Structure

### 2.1 File as Module

Every source file uses the `.relang` extension. The host supplies a source root, shown here as `src/`. Each source file defines one module.

```
src/
├── main.relang           # module: main
├── orders.relang         # module: orders
├── users/
│   ├── types.relang      # module: users.types
│   └── service.relang    # module: users.service
└── utils/
    └── helpers.relang    # module: utils.helpers
```

### 2.2 Module Name

Remove the source root and suffix, then join the path segments with dots. Every segment is a case-sensitive identifier. Reject duplicate module names, invalid segments and paths outside the source root.

- `src/orders.relang` → `orders`
- `src/users/types.relang` → `users.types`

---

## 3. Exports

### 3.1 Public by Default

Top-level declarations are public by default:

```relang program
// orders.relang

type Order {                    // public
    id: String
    total: Int
}

fn calculateTotal(items: [Item]): Int {    // public
    items.map { it.price }.sum()
}

fn processOrder(orderId: String): Result {   // public
    submit(orderId)
}
```

### 3.2 Private Declarations

Use `private` for internal items:

```relang program
// orders.relang

private const INTERNAL_RATE = 0.1

private fn internalHelper(x: Int): Int {
    x * 2
}

fn publicFunction(): Int {
    internalHelper(10)      // OK — same module
}
```

### 3.3 What Can Be Exported

- Types (`type`, `sealed`)
- Functions (`fn`)
- Constants (`const`) initialized from scalar literals
- Signal declarations (`signal`) with transferable fields

---

## 4. Imports

An import names a module relative to the configured source root. Resolve local declarations and explicitly imported bindings in the current module. Namespace members require a qualified name. Reject collisions between visible declarations or imported names and reject unresolved paths. An alias can disambiguate imports. Only a public binding may be re-exported.

Resolve constructors through the same bindings as functions. A record and a function cannot share a visible name in the same scope. A qualified call such as `Orders.Order(...)` or an explicit import alias can distinguish constructors from different modules.

### 4.1 Import Specific Items

```relang program
import Order, OrderItem from orders
import User from users.types
```

```relang statements
let order = Order(id: "123", total: 100)
```

### 4.2 Import All with Namespace

```relang program
import * as Orders from orders
```

```relang statements
let order = Orders.Order(id: "123", total: 100)
let total = Orders.calculateTotal(items)
```

### 4.3 Import All into Scope

```relang program
import * from orders
```

```relang statements
let order = Order(id: "123", total: 100)
```

**Use sparingly** — can cause name conflicts.

### 4.4 Aliased Import

```relang program
import Order as CustomerOrder from orders
import User as CustomerUser from users.types
```

```relang statements
let order = CustomerOrder(id: "123", total: 100)
```

---

## 5. Module Dependencies

### 5.1 No Circular Dependencies

```
// ✗ INVALID
orders.relang imports users.relang
users.relang imports orders.relang  // Circular!
```

### 5.2 Dependency Direction

Common pattern:
```
main.relang
    ├── orders.relang
    │       └── types.relang
    └── users.relang
            └── types.relang
```

Shared types in module `common.types`, defined in `common/types.relang` under the source root.
```
main.relang
    ├── orders.relang ──┐
    └── users.relang ───┴── common/types.relang
```

---

## 6. Package boundaries

The host maps dependencies to source modules before compilation. Package manifests, version selection and the mapping of external package names are runtime or build-tool concerns in v0.1. A dependency called `http-client` could be exposed as the module `http_client`. A hyphen is not an identifier character.

```relang program
import HttpClient from http_client
import JsonReader as Reader from stdlib.json
export Order as CustomerOrder from orders
```

```relang reject
import HttpClient from http-client
```

---

## 7. Standard Library

### 7.1 Core Modules

| Module | Contents |
|--------|----------|
| `stdlib.json` | JSON parsing/serialization |
| `stdlib.text` | String utilities |
| `stdlib.time` | Duration, Timestamp helpers |
| `stdlib.collections` | Advanced collection functions |

### 7.2 Auto-Imported

These are available without import:
- Primitive types (`Int`, `Float`, `Bool`, `String`, etc.)
- Core types (`Failure`, `Unit`, `None`) and value `none`
- Built-in functions (`print`, `assert`)

---

## 8. Visibility Rules

### 8.1 Access Levels

| Modifier | Visibility |
|----------|------------|
| (none) | Public — accessible from any module |
| `private` | Module-only — same file only |

### 8.2 Type Member Visibility

All type fields are public:

```relang program
type User {
    id: String      // always accessible
    name: String    // always accessible
}
```

**Rationale**: Types are data containers. Encapsulation is at the module level, not type level.

---

## 9. Sealed Types Across Modules

Keep a sealed group and its variants in the same module with the same visibility. Export the complete group together so importing clients can check exhaustiveness.

### 9.1 Sealed in Same Module

```relang program
// errors.relang

sealed type AppError = NotFound | Unauthorized | ServerError

type NotFound : AppError { resource: String }
type Unauthorized : AppError { reason: String }
type ServerError : AppError { message: String }
```

### 9.2 Cannot Extend Sealed Externally

```relang
// other.relang
import AppError from errors

// ✗ INVALID — cannot add variants to sealed from another module
type CustomError : AppError { code: Int }
```

**Rationale**: Sealed types enable exhaustive matching. External extension would break this guarantee.

---

## 10. Module Initialization

### 10.1 No Implicit Initialization

Modules contain declarations only. A `const` initializer must be a scalar literal. The compiler rejects string interpolation in constants, even when the embedded expression could be folded. Escape a dollar sign to include it as literal text.

```relang program
const PRICE_FIELD = "\$price"
```

```relang
// ✗ NOT ALLOWED — top-level expressions
print("Module loaded")
let x = computeSomething()
const TOKEN = "${now()}"  // Compile error. Interpolation in a constant.

// ✓ OK — declarations only
const CONFIG = "value"
fn helper(): Int { 42 }
```

### 10.2 Workflow Entry Points

Execution starts from workflows, not module code:

```relang program
// main.relang

fn main(): Unit {
    print("Application started")
    runApp()
}
```

---

## 11. Re-exports

An `export` exposes selected public names from another module. It cannot change a private declaration to public. Re-export edges follow the same cycle and ambiguity rules as imports.

### 11.1 Re-export from Another Module

```relang program
// api.relang — public API surface

// Re-export specific items
export Order, OrderItem from orders
export User from users.types

// Re-export with alias
export processOrder as submitOrder from orders
```

### 11.2 Aggregating Module

```relang program
// models.relang — aggregate all model types

export * from orders.types
export * from users.types
export * from products.types
```

Usage:
```relang program
import Order, User, Product from models
```

---

## 12. Summary

| Syntax | Meaning |
|--------|---------|
| `import X from mod` | Import specific item |
| `import X, Y from mod` | Import multiple items |
| `import * from mod` | Import all into scope |
| `import * as M from mod` | Import all under namespace |
| `import X as Y from mod` | Import with alias |
| `private fn/type/const` | Module-private declaration |
| `export X from mod` | Re-export from another module |

**Key principles:**
- One file = one module
- Public by default, `private` for internal
- Explicit imports, no globals
- No circular dependencies
- Sealed types cannot be extended externally

---

*End of proposal*
