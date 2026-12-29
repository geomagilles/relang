type Pair = Int & Int
type Row = Pair & Int
let left: Row = (1 & 2 & 3);
let right = (1 & (2 & 3));
let ((a & b) & c) = left;
let (x & (y & z)) = right;
var total = 0;
for (p & q) in [(2 & 2), (x & z)] { total = total + p * q; }
let same = left == right;
"$left/$right/$same/$a/$b/$c/$y/$total"
