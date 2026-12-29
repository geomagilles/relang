fn items(): [Int] {
    await timer(0ms);
    [1, 1, 2, 3, 4]
}
fn read(x: Int): Int {
    await timer(0ms);
    x
}
var total = 0;
for item in items() {
    if item == 2 { continue; }
    if item == 4 { break; }
    for i in 0..=1 {
        if i == 0 { continue; }
        total = total * 10 + read(item);
    }
}
total
