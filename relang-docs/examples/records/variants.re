type Status = Pending | Paid
type Pending {}
type Paid { id: Int }
let payment: Status = Paid(42);
payment
// Result: Paid { id: 42 }
