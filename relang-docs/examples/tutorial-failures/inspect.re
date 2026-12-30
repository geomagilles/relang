let outcome = request("stock", 1, 1, 5s);
await outcome;
outcome.hasFailed()
// After resume: true
