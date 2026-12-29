type Order { id: Int, quantity: Int = 1, note: String?, fee: Int? = 7 }
type Marker {}
signal Shipped { order: Order }
let marker = Marker();
let message = Shipped(Order(42));
let Order { id, note, fee } = message.order;
var total = 0;
for Order { quantity } in [message.order, Order(quantity: 2, id: 43)] {
    total = total + quantity;
}
"$id/$note/$fee/$total/${Order(8).id}"
