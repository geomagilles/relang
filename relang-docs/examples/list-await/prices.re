let price = request("echo", 7, 1, 5s);
let quantity = request("echo", 3, 1, 5s);
await [price, price, quantity]
// After 2 resumes: [7, 7, 3]
