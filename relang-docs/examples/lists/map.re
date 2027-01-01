let prices = [3, 3, 5]
let doubled = prices.map { it * 2 }
let labels = doubled.map { price -> "Cost $price" }
labels[1]
// Result: Cost 6
