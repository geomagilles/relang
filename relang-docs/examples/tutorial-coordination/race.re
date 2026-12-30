let primary = request("echo", 21, 1, 5s);
let backup = request("echo", 22, 1, 5s);
await (primary or backup)
// After resume: 21
