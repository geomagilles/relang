let a = if false { request("echo", 2, 1, 1h) } else { timer(0ms) };
let b = if false { request("echo", 2, 1, 1h) } else { timer(0ms) };
let winner = await (a or timer(1h));
let c = timer(0ms);
let pair = await (b and c);
let won = "$winner" == "${a.data()}";
let joined = "$pair" == "(${b.data()} & ${c.data()})";
"$won/$joined"
