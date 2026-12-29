type Quote {
    first: Int, second: Int,
    fee: Int = delayed(first + 1),
    total: Int = fee + second
}
fn delayed(n: Int): Int { await timer(0ms); return n; }
let quote = Quote(second: 4, first: delayed(3));
let Quote { total, first, second, fee } = quote;
"$first/$second/$fee/$total"
