type Quote {
    price: Int,
    fee: Int = delayed(price),
    note: String? = "estimated"
}
fn delayed(n: Int): Int {
    await timer(0ms);
    n / 10
}
let first = Quote(30);
let second = Quote(30, fee: 0, note: none);
(first.fee & first.note & second.note)
// After resume: ((3 & estimated) & none)
