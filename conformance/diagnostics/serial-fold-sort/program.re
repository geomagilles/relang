fn fetch(n: Int): !Int = await request("echo", n, 1, 10s)
fn sum(xs: [Int]) = xs.reduce(0) { a, x -> a + (fetch(x) catch 0) }
fn order(xs: [Int]) = xs.sortedBy { fetch(it) catch 0 }
let empty: [Int] = []
sum(empty)
order(empty)
42
