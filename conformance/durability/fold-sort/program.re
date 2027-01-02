var visited = 0
let values = [31, 12, 21].sortedBy {
    visited = visited * 100 + it
    await timer(0ms)
    it % 10
}
let folded = values.reduce(0) { total, n ->
    await timer(0ms)
    total * 100 + n
}
if visited == 311221 { folded } else { 0 }
