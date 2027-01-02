[3, 5, 2].reduce(0) { total, amount ->
    await timer(0ms)
    total + amount
}
// After 3 resumes: 10
