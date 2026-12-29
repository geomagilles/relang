sealed type Decision = Approved | Declined
type Approved: Decision {}
type Declined: Decision { reason: String }
let item: Decision = Approved();
match item { Declined { reason } -> "no", _ -> "ok" }
