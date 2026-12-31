let stock = request("stock", 1, 1, 5s);
let price = request("echo", 7, 1, 5s);
let both = stock and price;
wait both;
let pending = not (price.isResolved());
let amount: Int = await price catch return;
match both.failure() {
    f: AndFailed -> pending and amount == 7 and f.cause.meta.sourceId == stock.id,
    _ -> false
}
// After 2 resumes: true
