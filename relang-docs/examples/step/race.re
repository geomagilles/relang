// Step script
let first = dispatch("echo", 7);
let second = dispatch("echo", 7);
let race = first or second;
let winner = wait race catch return;
await first catch return;
let again = wait race catch return;
winner == second and again == second
// Event: 100 start echo(7) echo(7) wait=race(0,1)
// Event: 200 1=7 wait=0
// Event: 200 0=7 result=true
