fn unsafe(value: Int?): Int {
    var x: Int? = value;
    if x != none {
        x = none;
        return x + 1
    }
    return 0
}
unsafe(42)
