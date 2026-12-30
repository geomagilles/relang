fn pair(left: Int, right: Int) = (left & right)
var log = 0;
let result = pair(
    right: if true { log = log * 10 + 1; 7 } else { 0 },
    left: if true { log = log * 10 + 2; 3 } else { 0 }
);
(result & log)
// Result: ((3 & 7) & 12)
