let stock: Map<String, Int> = { "tea": 2 };
let updated = stock.put("tea", 3);
let before = stock["tea"] ?? 0;
let after = updated["tea"] ?? 0;
"$before/$after"
// Result: 2/3
