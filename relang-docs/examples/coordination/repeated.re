let alarm = timer(1s);
let pair = alarm and alarm;
let (first & second) = wait pair catch return;
let (x & y) = await pair catch return;
first == second and x == y
// After resume: true
