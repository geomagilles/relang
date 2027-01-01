fn check(n: Int): Bool { await request("echo", n, 1, 10s) catch 0; n > 0 }
fn test0(xs: [Int]) = xs.filter { check(it) }
fn test1(xs: [Int]) = xs.find { check(it) }
fn test2(xs: [Int]) = xs.any { check(it) }
fn test3(xs: [Int]) = xs.all { check(it) }
let empty: [Int] = []
test0(empty)
test1(empty)
test2(empty)
test3(empty)
42
