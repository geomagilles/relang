type Number = Int | Float | Int
type Pair = Number & Number
fn last(): Float { await timer(0ms); return 2.5; }
var count = 0;
let saved: Pair = (if true { count = count + 1; 42 } else { 0 } & last());
await timer(0ms);
let (a & b) = saved;
"$a/$b/$count"
