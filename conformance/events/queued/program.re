let a = dispatch("echo", 7);
let b = dispatch("echo", 5);
let first = await a;
let c = dispatch("echo", first * 100);
let second = await b;
(await c) + second;
