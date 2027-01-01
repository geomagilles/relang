let values = [1, 2, 3]
var visited = 0
let kept = values.filter { n ->
    visited += 1
    n > 1
}
let first = values.find {
    visited += 1
    it == 2
}
let some = values.any {
    visited += 1
    it == 1
}
let every = values.all {
    visited += 1
    it < 2
}
"${kept[0]}/${kept[1]}/${first!}/$some/$every/$visited"
