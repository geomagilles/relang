var total = 0
let values = [1, 1].map {
    total += it
    it + 1
}
let prefix = values.map { n -> n + total }
"${values[0]}/${values[1]}/$total/${prefix[1]}"
