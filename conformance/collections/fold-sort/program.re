let xs = [31, 12, 21, 11]
let total = xs.reduce(0) { a, x -> a + x }
let ordered = xs.sorted()
let byUnit = xs.sortedBy { it % 10 }
let empty: [Int] = []
let initial = empty.reduce(7) { a, x -> a + x }
let first = ordered?[0] ?? 0
let last = ordered?[-1] ?? 0
if xs == [31, 12, 21, 11] and byUnit == [31, 21, 11, 12]
    and empty?[0] == none and empty?[-1] == none {
    total + initial + first + last
} else { 0 }
