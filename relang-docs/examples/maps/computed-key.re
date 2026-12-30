let original: Map<Int, String> = {};
let key = 2 + 3;
let names = original.put(key, "tea");
(original[5] ?? "missing" & names[5] ?? "missing")
// Result: (missing & tea)
