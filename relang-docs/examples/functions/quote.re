fn quote(attempts: Int): Int {
    if attempts <= 0 { return 20 }
    let reply: !Int = await request("stock", attempts, 1, 5s)
    reply catch estimate(attempts - 1)
}
fn estimate(left: Int): Int = 1 + quote(left)
(quote(0) & quote(2))
// After 2 resumes: (20 & 22)
