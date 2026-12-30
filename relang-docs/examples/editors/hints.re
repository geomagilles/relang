fn prices() = [20, 22]
fn shipping(): Int {
    await timer(1s)
    5
}
let items = prices()
let charges = [items[0], shipping()]
charges
// After resume: [20, 5]
