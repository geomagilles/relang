var prices = [7];
let original = prices;
prices = prices.append(9);
(original[-1] & prices[-1])
// Result: (7 & 9)
