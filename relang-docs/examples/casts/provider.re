fn read(): Float = await request("echo", 42.0, 1, 5s)
read() as Int
// After resume: 42
