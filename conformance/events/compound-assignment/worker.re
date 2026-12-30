var total = 10
total += if total == 10 {
    total = 40
    let delta: Int = await request("echo", 3, 1, 10s) catch return
    if delta == 0 { return total }
    delta
} else { 0 }
total
