fn reserve(): !Int {
    let stock = request("stock", 1, 1, 1ms);
    await stock catch return;
    return 42;
}
let result = reserve();
match result { is ActionTimedOut -> "ActionTimedOut", _ -> "unexpected" }
