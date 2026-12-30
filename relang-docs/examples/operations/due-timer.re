let due = timer(d: 0ms);
let before = due.isResolved();
await due;
(before & due.hasSucceeded())
// After resume: (false & true)
