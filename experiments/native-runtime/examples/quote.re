fn price(quantity) {
    return quantity * await pending();
}
let subtotal = price(3);
subtotal + await pending();
