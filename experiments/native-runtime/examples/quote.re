fn price(quantity: Int) {
    return quantity * await pending();
}
let subtotal = price(3);
subtotal + await pending();
