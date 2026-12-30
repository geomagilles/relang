type Line { price: Int, quantity: Int }
fn total(line: Line): Int = line.price * line.quantity
let order = Line(price: 7, quantity: 3);
total(order)
// Result: 21
