type Decision = Approved | Declined
type Approved {}
type Declined { reason: String }
let item: Decision = Approved();
match item { Declined { reason } -> "no", _ -> "ok" }
