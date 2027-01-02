fn score(n: Int): !Int = await request("echo", n, 1, 10s)
let ordered = [3, 1, 2].sortedBy { score(it) catch 0 }
ordered == [1, 2, 3]
// After 3 resumes: true
