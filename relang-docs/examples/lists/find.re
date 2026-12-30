let scores = [2, 8, 6];
let empty: [Int] = [];
let first = scores.find { it > 5 } ?? 0;
(first & empty.all { it > 5 })
// Result: (8 & true)
