fn quantity(): !Int = await request("stock", 1, 1, 5s);
quantity() catch await request("echo", 42, 1, 5s)
// After 2 resumes: 42
