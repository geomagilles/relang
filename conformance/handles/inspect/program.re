let outcome = request("stock", 1, 1, 1ms);
let before = not (outcome.isResolved());
await outcome;
before and outcome.isFailed()
