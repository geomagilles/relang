type Order { id: Int, quantity: Int = 1, note: String? }
let order = Order(id: 42);
let { id, note } = order;
var total = 0;
for { quantity } in [order, Order(43, quantity: 2)] {
    total = total + quantity;
}
"$id/$note/$total"
// Result: 42/none/3
