var total = 0;
for price in [7, 3] {
    let amount: Int = await request("echo", price, 1, 5s);
    total = total + amount;
}
total
// After 2 resumes: 10
