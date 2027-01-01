fn fetch(n: Int) = await request("echo", n, 1, 10s)
fn run(xs: [Int]) = xs.map { request("echo", it, 1, 10s) }.map { await it }
let empty: [Int] = []
run(empty)
42
