fn reserve(): !Int {
    let count: Int | Failure = await request("stock", 1, 1, 5s);
    count! + 1
}
reserve()
// After resume: Root FAILED ActionFailed
