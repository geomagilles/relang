fn reserve() {
    let stock = request("stock", 1, 1, 5s);
    (await stock)!;
    return 42;
}
match reserve() {
    is ActionFailed -> "ActionFailed",
    is Failure -> "unavailable",
    _ -> "available"
}
// After resume: ActionFailed
