type Status = Pending | Paid
type Pending {}
type Paid { id: Int }
let first: Status = Pending();
let second: Status = Paid(42);
"$first/$second"
