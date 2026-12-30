fn accepted(n: Int): Bool {
    await timer(0ms);
    n > 1
}
[1, 2, 3].find { accepted(it) }
// After 2 resumes: 2
