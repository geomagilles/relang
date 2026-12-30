let price = request("echo", 21, 1, 5s);
let count = request("echo", 2, 1, 5s);
await (price and count)
// After 2 resumes: (21 & 2)
