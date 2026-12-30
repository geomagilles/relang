fn key(): Int { await timer(0ms); return 1 }
let unavailable: Map<Int, Int>? = none;
let empty: Map<Int, Int> = {};
let first = unavailable?[key()] ?? 0;
let second = empty?[key()] ?? 7;
first + second
// After resume: 7
