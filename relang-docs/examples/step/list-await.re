// Step script
let first = dispatch("echo", 7);
let second = dispatch("echo", 3);
await [first, first, second]
// Event: 100 start echo(7) echo(3) wait=0
// Event: 150 1=3 wait=0
// Event: 200 0=7 result=[7, 7, 3]
