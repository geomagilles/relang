fn pause(value: Int): Int { await timer(0ms); return value; }
fn sum(a: Int = pause(1), depth: Int, b: Int = pause(a + 1), tail: Int): Int {
    let value = a * 1000 + depth * 100 + b * 10 + tail;
    if depth == 0 { return value; }
    return value + sum(tail: 7, depth: 0);
}
var effects = 0;
let result = sum(
    tail: if true { effects = effects * 10 + 3; effects; } else { 0 },
    depth: pause(if true { effects = effects * 10 + 4; 1; } else { 0 })
);
"$result/$effects";
