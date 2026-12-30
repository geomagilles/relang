fn read(): Int = await request("echo", 1, 1, 5s)
let n: Int = read();
n
// After resume: 1
