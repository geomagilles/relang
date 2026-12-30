fn primary(): !Int = await request("primary", 1, 1, 1ms)
fn observe(task: *Timestamp): Int {
    await task
    2
}
fn backup(task: *Timestamp = timer(0ms)): Int {
    await task
    10 + observe(task)
}
fn load(): Int = primary() catch backup()
fn left(depth: Int): Int {
    if depth == 0 { return load() }
    depth + right(depth - 1)
}
fn right(depth: Int): Int = 10 * depth + left(depth - 1)
18 + left(2)
