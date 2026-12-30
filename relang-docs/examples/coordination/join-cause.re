let stock = request("stock", 1, 1, 5s);
let price = request("echo", 7, 1, 5s);
let both = stock and price;
await both;
match both.failure() {
    f: AndFailed -> f.cause.meta.sourceId == stock.id,
    _ -> false
}
// After resume: true
