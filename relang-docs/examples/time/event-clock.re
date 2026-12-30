// Step script
let started = now();
let same = started == now();
await dispatch("echo", 1);
same and started != now()
// Event: 100 start echo(1) wait=0
// Event: 250 0=1 result=true
