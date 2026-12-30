fn price(quantity: Int) {
    return quantity * (await dispatch("quote", quantity));
}
let subtotal = price(4);
subtotal + (await dispatch("tax", subtotal));
