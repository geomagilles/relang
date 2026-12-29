let a = timer(0ms);
let b = timer(0ms);
let pair = await (a and b);
"$pair" == "(${a.data()} & ${b.data()})"
