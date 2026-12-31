let stock = request("stock", 1, 1, 5s);
let price = request("echo", 7, 1, 5s);
let both = stock and price;
await both;
price.cancel();
match both.failure() {
    f: AndFailed -> price.hasFailed() and f.cause.meta.sourceId == stock.id,
    _ -> false
}
// After resume: true
