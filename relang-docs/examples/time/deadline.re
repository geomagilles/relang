let start = now();
let deadline = start + 2s;
let alarm = timer(at: deadline);
await alarm;
now() - start
// After resume: 2s
