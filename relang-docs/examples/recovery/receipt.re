let amount: Int = await request("echo", 7, 1, 5s);
let total: Int = await request("echo", amount * 3, 1, 5s);
total
// After 2 resumes: 21
