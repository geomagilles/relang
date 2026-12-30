let a: Map<String, Int?> = { "x": 1, "y": none };
let b = a.put("x", 1);
let c: Map<String, Int?> = { "x": 1 };
a == b and a != c
// Result: true
