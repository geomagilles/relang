sealed type Status = Pending | Paid
type Pending: Status {}
type Paid: Status { id: Int }
let receipt: Status = Paid(42);
await timer(0ms);
"$receipt"
