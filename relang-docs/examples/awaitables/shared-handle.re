let price = request("echo", 21, 1, 5s);
let copy = price;
let first: Int = await price;
let second: Int = await copy;
first + second
// After resume: 42
