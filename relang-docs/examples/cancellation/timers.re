let first = timer(1s);
let second = timer(2s);
let tasks = [first, second, first];
let stopped = tasks.cancel();
first.cancel();
first.hasFailed() and second.hasFailed()
// Result: true
