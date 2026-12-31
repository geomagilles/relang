let a = timer(1s);
let b = request("echo", 7, 1, 5s);
let c = timer(2s);
let race = a or b;
let pair = b and c;
await pair catch return;
race.hasSucceeded() and b.hasSucceeded() and pair.hasSucceeded()
// After 3 resumes: true
