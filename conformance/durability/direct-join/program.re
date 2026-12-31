fn hide(group: *(Timestamp & Timestamp)): *(Timestamp & Timestamp) = group
let a = timer(0ms)
let b = timer(0ms)
let c = timer(0ms)
let bc = b and c
let chain = a and b and c
let nested = a and (b and c)
let named = a and bc
let hidden = a and hide(bc)
let ((left & middle) & right) = wait chain catch return
let (first & inner) = wait nested catch return
let (head & tail) = wait named catch return
let (x & y) = wait hidden catch return
let (one & two) = wait (a and a) catch return
let ((ta & tb) & tc) = await chain catch return
let (start & (next & end)) = await nested catch return
await timer(0ms) catch return
let (again & saved) = wait hidden catch return
let direct = left == a and middle == b and right == c
let grouped = first == a and inner != bc and head == a and tail == bc
let aliases = x == a and y == bc and one == a and two == a and again == x and saved == y
direct and grouped and aliases and ta == start and tb == next and tc == end
