type Item { price: Int }
type Cart { items: [Item] }
let reply: Json = await request("echo", { "items": [{ "price": 7 }] }, 1, 5s);
let cart = reply as Cart;
cart.items[0].price
// After resume: 7
