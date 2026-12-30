type State = Ready | Waiting
type Ready {}
type Waiting { pending: [*Timestamp] }
let data: State = Ready();
request("save", data, 1, 1h)
