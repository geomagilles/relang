let stock = request("stock", 1, 1, 5s);
await stock;
match stock.failure() {
    f: ActionFailed -> match f.actionError {
        error: HostError -> error.reason,
        _ -> "another family"
    },
    _ -> "no action error"
}
// After resume: inventory unavailable
