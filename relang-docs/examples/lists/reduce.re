let amounts = [3, 5, 2]
let sum = amounts.reduce(0) { total, amount -> total + amount }
let digits = amounts.reduce("") { text, amount -> "$text$amount" }
"$sum/$digits"
// Result: 10/352
