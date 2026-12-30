type Line { price: Int, quantity: Int = 1 }
let item = Line(7, quantity: 3);
let { price, quantity } = item;
price * quantity
// Result: 21
