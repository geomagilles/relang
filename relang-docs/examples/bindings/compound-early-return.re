fn update(): Int {
    var total = 10
    total += if true {
        total = 40
        return total
    } else { 0 }
    total
}
update()
// Result: 40
