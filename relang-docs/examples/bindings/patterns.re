type Line { price: Int, quantity: Int }
let { quantity, price } = Line(price: 7, quantity: 3);
let (subtotal & fee) = (price * quantity & 2);
subtotal + fee
// Result: 23
