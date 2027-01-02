fn late() {
    let tasks = [request("echo", 1, 1, 1h)]
    await timer(1s)
    tasks.concurrency(1)
}
fn start(x: Int) {
    let h = request("echo", x, 1, 1h)
    await timer(1s)
    h
}
fn batch() = [1, 2].map { start(it) }.concurrency(1)
42
