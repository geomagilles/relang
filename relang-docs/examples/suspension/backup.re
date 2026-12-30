fn price(): !Int = await request("stock", 1, 1, 5s)
fn estimate(): !Int = await request("echo", 20, 1, 5s)
let total = 3 + (price() catch estimate() catch 0);
total
// After 2 resumes: 23
