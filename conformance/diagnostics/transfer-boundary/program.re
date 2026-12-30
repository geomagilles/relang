sealed type State = Ready | Waiting
type Ready: State {}
type Waiting: State { pending: [*Timestamp] }
let data: State = Ready();
request("save", data, 1, 1h)
