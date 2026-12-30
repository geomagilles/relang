let alarm = timer(1s);
let copy = alarm;
let before = copy.hasSucceeded();
await alarm;
await copy;
(before & copy.hasSucceeded())
// After resume: (false & true)
