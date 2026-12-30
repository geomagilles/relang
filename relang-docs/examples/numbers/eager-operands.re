fn read(): Int = await request("echo", 2, 1, 5s)
Int.parse("bad") +? read()
// After resume: none
