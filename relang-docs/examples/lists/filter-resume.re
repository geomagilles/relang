var visits = 0
let kept = [1, 2, 3].filter { score ->
    [2, 3].any {
        visits += 1
        await timer(0ms)
        it == score
    }
}
if kept == [2, 3] { visits } else { 0 }
// After 5 resumes: 5
