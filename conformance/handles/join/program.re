let a = timer(0ms);
let b = timer(0ms);
let pair = await (a and b);
"$pair" == "(${a.value()} & ${b.value()})"
