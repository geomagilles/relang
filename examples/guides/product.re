type PriceAndCount = Int & Int
let line: PriceAndCount = (7 & 3);
let (price & quantity) = line;
price * quantity
// Result: 21
