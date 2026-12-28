let a = if false { timer(1s) } else { resolved(2) };
let b = if false { timer(1s) } else { resolved(2) };
let winner = await (a or resolved(3));
let pair = await (b and resolved(3));
"${winner}/${pair}"
