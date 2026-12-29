let a = timer(0ms);
let b = timer(0ms);
let c = timer(0ms);
let x = await a;
let y = await b;
let z = await c;
fn pair(left: *Timestamp, right: *Timestamp) = left and right
fn both(left: *Timestamp, right: *Timestamp) = pair(left, right) and pair(left, right)
let three = pair(a, b) and c;
let first = await three;
let four = await both(a, b);
let joined = a and b;
let selected = if 1 == 1 { joined } else { joined };
let branch = await (selected and c);
let race = (a and b) or (b and c);
let nested = await (race and c);
let result = "$first/${three.data()}/$four/$branch/$nested";
result == "(($x & $y) & $z)/(($x & $y) & $z)/(($x & $y) & ($x & $y))/(($x & $y) & $z)/(($x & $y) & $z)"
