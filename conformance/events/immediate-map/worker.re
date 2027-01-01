fn delta(n: Int): !Int = await request("echo", n, 1, 10s)
var total = 10
let sums = [1, 2, 3, 4].map {
    total += (delta(it) catch return)
    total
}
if sums == [11, 13, 16, 20] { total } else { 0 }
