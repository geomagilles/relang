let empty: [Int] = []
let seed = empty.reduce(7) { total, n -> total + n }
let amounts = [5, 2, 8]
let first = amounts?[0] ?? 0
let last = amounts?[-1] ?? 0
if empty?[0] == none and empty?[-1] == none { seed + first + last } else { 0 }
// Result: 20
