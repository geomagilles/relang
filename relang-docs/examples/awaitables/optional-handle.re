let alarm: *Timestamp? = timer(1s);
let outcome = await alarm!;
outcome is Timestamp
// After resume: true
