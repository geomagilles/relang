type Pair = Int & Int
fn sum(pair: Pair): Int {
    let (a & b) = pair;
    a + b
}
sum((2 & 2))
// Result: 4
