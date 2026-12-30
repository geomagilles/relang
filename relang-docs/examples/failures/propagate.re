fn reserve(): !Int {
    let count: Int = await request("stock", 1, 1, 5s) catch return;
    count + 1
}
reserve()
// After resume: Root FAILED ActionFailed
