fn index(n: Int): Int {
    await timer(0ms);
    return n
}
fn low(): Int? { return none }
let absent: [Int]? = none;
let skipped = absent?[index(1)..index(2)]?[index(0)] ?? 0;
let xs = [10, 20, 30];
let missing = xs?[low()..index(2)]?[index(0)] ?? 7;
let last = xs[index(1)..=index(2)][index(-1)];
"$skipped/$missing/$last"
