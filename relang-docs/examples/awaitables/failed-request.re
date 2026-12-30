let stock = request("stock", 1, 1, 5s);
await stock;
match stock.failure() {
    f: ActionFailed -> f.actionError.reason,
    _ -> "no action error"
}
// After resume: inventory unavailable
