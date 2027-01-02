let empty: [Int] = []
let jobs = empty.map { request("echo", it, 1, 10s) }
jobs.reduce(0) { a, job -> let n: Int = await job catch 0; a + n }
jobs.sortedBy { let n: Int = await it catch 0; n }
42
