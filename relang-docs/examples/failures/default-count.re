fn count(): !Int = await request("stock", 1, 1, 5s)
let available: Int = count() catch 0;
available
// After resume: 0
