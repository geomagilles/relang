fn price(quantity: Int) {
    return quantity * await pending();
}
let subtotal = price(4);
subtotal + await pending();
