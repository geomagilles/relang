sealed type Decision = Approved | Declined
type Approved: Decision {}
type Declined: Decision { reason: String }
fn decide(): Decision {
    await timer(0ms);
    return Declined("late")
}
match decide() {
    is Approved -> "ok",
    d: Declined -> {
        let Declined { reason } = d;
        await timer(0ms);
        "$reason/${d.reason}"
    }
}
