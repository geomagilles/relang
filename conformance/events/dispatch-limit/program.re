let tasks = [1, 2, 3, 4].map { dispatch("echo", it) }.concurrency(3)
let values = tasks.map { let value: Int = await it catch 9; value }
values.reduce(0) { n, x -> n * 10 + x }
