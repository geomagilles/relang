fn read(n: Int): Int = await request("echo", n, 1, 5s)
"from ${read(2)} to ${read(5)}"
// After 2 resumes: from 2 to 5
