type Line { price: Int, count: Int = 1 }
let cart = [Line(7), Line(5, count: 3)];
var total = 0;
for Line { price, count } in cart {
    total = total + price * count;
}
total
// Result: 22
