let first = request("echo", 20, 1, 10s)
let other = request("echo", 22, 1, 10s)
let group = first and other
let (a & b) = wait group catch return
let (x & y) = await group catch return
let left: Int = x
let right: Int = y
if a == first and b == other and left == 20 { left + right } else { 0 }
