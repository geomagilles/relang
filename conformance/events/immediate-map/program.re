fn delta(n: Int): !Int = await dispatch("echo", n)
var total = 10
let sums = [1, 2, 3, 4].map {
    total += (delta(it) catch return)
    total
}
if sums == [11, 13, 16, 20] { total } else { 0 }
