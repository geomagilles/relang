let a = timer(0ms);
let alias = a;
let before = not (alias.isResolved());
let first = await a;
let b = timer(0ms);
await b;
let winner = await (alias or b);
before and alias.hasSucceeded() and "$winner" == "$first" and "${await alias}" == "$first"
