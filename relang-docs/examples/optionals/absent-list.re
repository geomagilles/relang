let missing: [Int]? = none;
let empty: [Int]? = [];
let a = missing?.all { it > 0 };
let b = empty?.all { it > 0 };
(a & b)
// Result: (none & true)
