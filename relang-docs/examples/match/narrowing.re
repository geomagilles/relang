type Decision = Approved | Declined
type Approved {}
type Declined { reason: String }
let reply: Decision = Declined("late");
let denied = reply is not Approved;
let message = match reply {
    is Declined -> reply.reason,
    is Approved -> "ok"
};
"$denied/$message"
// Result: true/late
