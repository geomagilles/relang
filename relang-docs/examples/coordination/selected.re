let a = timer(1s);
let b = timer(2s);
let pair = a and b;
let hidden: *(Timestamp & Timestamp) = pair;
let selected = wait pair catch return;
let values = await hidden catch return;
let (first & second) = selected;
let (early & late) = values;
first == a and second == b and early != late
// After 2 resumes: true
