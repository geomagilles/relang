let jobs: [*Int] = []
let results = await jobs.concurrency(18446744073709551617)
results?[0] == none
// Result: true
