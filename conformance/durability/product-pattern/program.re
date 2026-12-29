fn delayed(n: Int): Int { await timer(0ms); return n }
match (("1" & 40) & "2" & 2) {
    (("${delayed(1)}" & a) & "${delayed(2)}" & b) -> a + b,
    _ -> 0
}
