// Step script
let a = dispatch("load", 1);
let b = dispatch("load", 2);
let first = await a;
let second = await b;
first + second;
// Event: 123 start load(1) load(2) wait=0
// Event: 456 1=20 wait=0
// Event: 789 0=10 result=30
