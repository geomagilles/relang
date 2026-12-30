let cached = 1 == 2;
let x: Int = if cached { 1 } else { await request("echo", 2, 1, 5s) };
x + 1
// After resume: 3
