fn quantity(): !Int = await request("echo", 1, 1, 5s);
quantity() catch await request("echo", 42, 1, 5s)
// After resume: 1
