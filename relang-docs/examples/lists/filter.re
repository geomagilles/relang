let scores = [3, 8, 8, 5]
let passing = scores.filter { score -> score >= 6 }
passing == [8, 8]
// Result: true
