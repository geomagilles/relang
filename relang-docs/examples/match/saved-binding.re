type Decision = Approved | Declined
type Approved {}
type Declined { reason: String }
fn decide(): Decision {
    await timer(0ms);
    return Declined("late")
}
match decide() {
    is Approved -> "ok",
    d: Declined -> {
        let { reason } = d;
        await timer(0ms);
        "$reason/${d.reason}"
    }
}
// After 2 resumes: late/late
