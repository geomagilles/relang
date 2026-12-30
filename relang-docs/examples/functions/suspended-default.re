fn price(base: Int, fee: Int = await request("echo", base, 1, 5s)): Int = base + fee
(price(7, fee: 0) & price(7))
// After resume: (7 & 14)
