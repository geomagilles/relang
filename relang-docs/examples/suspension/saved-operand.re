fn charge(amount: Int): Int = await request("echo", amount, 1, 5s)
let total = charge(20) + charge(3);
total
// After 2 resumes: 23
