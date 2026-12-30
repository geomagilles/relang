// Step script
let first = dispatch("price", 1);
let second = dispatch("quantity", 2);
let price: Int = await first;
let quantity: Int = await second;
price * quantity
// Event: 100 start price(1) quantity(2) wait=0
// Event: 150 1=3 wait=0
// Event: 200 0=7 result=21
