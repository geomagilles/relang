fn fetch(n: Int): !Int = await request("echo", n, 1, 10s)
let values = [3, 5].map { fetch(it) catch return }
values[0] + values[1]
// After 2 resumes: 8
