type Status = Pending | Paid
type Pending {}
type Paid { id: Int }
let receipt: Status = Paid(42);
await timer(0ms);
"$receipt"
