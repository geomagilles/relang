fn fetch(n: Int) = await request("echo", n, 1, 10s)
[1, 2].map { fetch(it) }
