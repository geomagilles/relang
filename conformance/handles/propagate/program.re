fn reserve() {
    let stock = request("stock", 1, 1, 1ms);
    (await stock)!;
    return 42;
}
let result = reserve();
match result { is ActionTimedOut -> "ActionTimedOut", _ -> "unexpected" }
