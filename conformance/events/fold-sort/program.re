fn fetch(n: Int): !Int = await dispatch("echo", n)
var keys = 0
let xs = [11, 12, 23]
let ordered = xs.sortedBy {
    keys += 1
    let value = fetch(it) catch return
    value / 10
}
let total = ordered.reduce(0) { a, x ->
    let value: Int = await dispatch("echo", x + 100) catch return
    a + value - 100
}
if keys == 3 and ordered == xs { total } else { 0 }
