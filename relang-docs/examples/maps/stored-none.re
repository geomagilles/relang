let empty: Map<String, Int?> = {};
let recorded = empty.put("count", none);
(empty["count"] == recorded["count"] & empty == recorded)
// Result: (true & false)
