let a = request("echo", 7, 1, 5s);
let b = request("echo", 7, 1, 5s);
let race = b or a;
let first = wait race catch return;
let pending = not (b.isResolved());
await b catch return;
let again = wait race catch return;
pending and first == a and again == a and b.hasSucceeded()
// After 2 resumes: true
