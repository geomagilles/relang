fn read(): !Int = await request("stock", 1, 1, 5s)
read() catch 0
// After resume: 0
