var total = 10
total += if true {
    total = 40
    let reply: Int | Failure = await request("echo", 3, 1, 5s)
    reply catch return
} else { 0 }
total
// After resume: 13
