fn key(): String { await timer(0ms); return "x" }
fn read(n: Int): Int { await timer(0ms); return n }
let empty: Map<String, Int>? = none;
let skip = empty?.put(key(), read(9))?[key()] ?? 0;
let m: Map<String, Int> = { "x": read(1) };
let updated = m.put(key(), read(2));
let before = m[key()] ?? 7;
let after = updated?[key()] ?? 8;
"$skip/$before/$after"
