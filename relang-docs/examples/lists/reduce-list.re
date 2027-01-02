let doubled = [1, 2].reduce([]) { out: [Int], x -> out.append(x * 2) }
doubled == [2, 4]
// Result: true
