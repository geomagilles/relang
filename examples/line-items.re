type Line = Int & Int
let lines: [Line] = [(12 & 1), (5 & 2)];
var subtotal = 0;
for (price & quantity) in lines {
    subtotal = subtotal + price * quantity;
}
subtotal
// Result: 22
