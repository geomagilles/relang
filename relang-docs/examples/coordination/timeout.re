let deadline = timer(1s);
let work = request("echo", 7, 1, 5s);
await (work or deadline);
if deadline.hasSucceeded() { "elapsed" } else { "reply" }
// After resume: elapsed
