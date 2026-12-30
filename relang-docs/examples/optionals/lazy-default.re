fn backup(): Int {
    await timer(0ms);
    return 42
}
fn count(value: Int?): Int = value ?? backup()
let first = count(0);
let second = count(none);
(first & second)
// After resume: (0 & 42)
