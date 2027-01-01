var total = 0
let sums = [3, 3, 5].map {
    let amount = it
    await timer(0ms)
    total += amount
    total
}
"${sums[0]}, ${sums[1]}, $total"
// After 3 resumes: 3, 6, 11
