var total = 10
total += if total == 10 {
    total = 40
    let reply: Int | Failure = await request("echo", 3, 1, 10s)
    let delta = reply!
    if delta == 0 { return total }
    delta
} else { 0 }
total
