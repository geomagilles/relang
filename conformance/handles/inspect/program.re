let outcome = request("stock", 1, 1, 1ms);
let before = not (outcome.isResolved()) and not (outcome.hasSucceeded()) and not (outcome.hasFailed()) and outcome.value() == none;
await outcome;
before and outcome.isResolved() and outcome.hasFailed() and not (outcome.hasSucceeded()) and outcome.value() == none and outcome.failure() != none
