fn price(quantity: Int) {
    return quantity * (await dispatch("quote", quantity));
}
let subtotal = price(3);
subtotal + (await dispatch("tax", subtotal));
