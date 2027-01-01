let empty: [Int] = []
let missing: [Int]? = none
let kept = empty.filter { true }
let absent = missing?.filter { true }
kept == empty and absent == none and empty.find { true } == none
    and not empty.any { true } and empty.all { false }
// Result: true
