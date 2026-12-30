fn quantity(): Int = await request("echo", 2, 1, 5s)
let (label & (price & count)) = ("tea" & (7 & quantity()));
price * count
// After resume: 14
