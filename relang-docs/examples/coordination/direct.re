let a = timer(1s);
let b = timer(2s);
let c = timer(3s);
let chain = a and b and c;
let bc: *(Timestamp & Timestamp) = b and c;
let nested = a and bc;
let ((x & y) & z) = wait chain catch return;
let (left & right) = wait nested catch return;
x == a and y == b and z == c and left == a and right == bc
// After 3 resumes: true
