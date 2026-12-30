let a = request("echo", 7, 1, 5s);
let b = request("echo", 3, 1, 5s);
await (a and b)
// After 2 resumes: (7 & 3)
