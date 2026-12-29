sealed type Status = Pending | Paid
type Pending: Status {}
type Paid: Status { id: Int }
let first: Status = Pending();
let second: Status = Paid(42);
"$first/$second"
