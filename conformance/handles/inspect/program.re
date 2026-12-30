let outcome = request("stock", 1, 1, 1ms);
let before = not (outcome.isResolved()) and outcome.value() == none;
await outcome;
before and outcome.isFailed() and outcome.value() == none
