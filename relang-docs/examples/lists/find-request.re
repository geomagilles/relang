[3, 8, 9].find { score ->
    let reply: Int = await request("echo", score, 1, 10s) catch return
    reply >= 6
}
// After 2 resumes: 8
