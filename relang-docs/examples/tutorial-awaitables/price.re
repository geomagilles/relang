let price = request("echo", 21, 1, 5s);
let quantity = 2;
let amount: Int = await price;
amount * quantity
// After resume: 42
