fn test0(xs: [Int]) = xs.map { request("echo", it, 1, 10s) }.filter { await it catch 0; true }
fn test1(xs: [Int]) = xs.map { request("echo", it, 1, 10s) }.find { await it catch 0; true }
fn test2(xs: [Int]) = xs.map { request("echo", it, 1, 10s) }.any { await it catch 0; true }
fn test3(xs: [Int]) = xs.map { request("echo", it, 1, 10s) }.all { await it catch 0; true }
let empty: [Int] = []
test0(empty)
test1(empty)
test2(empty)
test3(empty)
42
