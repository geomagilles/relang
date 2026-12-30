fn ready(): Bool { await timer(0ms); true }
fn check(enabled: Bool): Bool = enabled and ready()
(check(false) & check(true))
// After resume: (false & true)
