var total: Int = 1;
let original = total;
if true {
    var total = 10;
    total = total + 1;
    await timer(0ms);
    if total != 11 { 1 / 0; }
}
total = total + 1;
await timer(0ms);
original * 10 + total
