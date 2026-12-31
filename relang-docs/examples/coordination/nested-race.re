let c = timer(1s);
let b = timer(2s);
let a = timer(3s);
let d = timer(4s);
let inner = c or d;
let pair = b and inner;
let race = a or pair;
let winner = wait race catch return;
let first = wait inner catch return;
winner == pair and first == c and not (d.isResolved())
// After 2 resumes: true
