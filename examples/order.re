fn shipping(): Int {
    await timer(1s);
    return 5;
}
let subtotal = 37;
subtotal + shipping()
// After resume: 42
