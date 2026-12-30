fn adjust(stop: Bool): Int {
    var total = 10
    total += if total == 10 {
        total = 40
        await timer(0ms)
        if stop { return total }
        3
    } else { 0 }
    total
}
let normal = adjust(false)
let early = adjust(true)
"$normal/$early"
