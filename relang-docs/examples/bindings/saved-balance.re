fn credit(): Int = await request("echo", 3, 1, 5s)
var balance = 20;
balance = balance + credit();
balance
// After resume: 23
