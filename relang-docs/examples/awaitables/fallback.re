let first = timer(1s);
let second = timer(2s);
let started = now();
let finished: Timestamp = await first or second catch started;
finished != started
// After resume: true
