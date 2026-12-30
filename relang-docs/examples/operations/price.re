let price: Int = await request("echo", 7, 1, 5s);
price * 3
// After resume: 21
