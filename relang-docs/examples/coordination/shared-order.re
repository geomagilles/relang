let a = timer(1ms);
let pair = a and a;
let first = pair or a;
let second = a or pair;
let left = wait first catch return;
let right = wait second catch return;
left == pair and right == a
// After resume: true
