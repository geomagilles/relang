fn count(tasks: [*Timestamp]?): Int {
    let results = await tasks
    if results == none { return 0 }
    var n = 0
    for result in results { n = n + 1 }
    n
}
fn collect(a: *Timestamp, many: Bool) = await (if many { [a, a] } else { a })
let a = timer(0ms)
let b = timer(0ms)
let missing = count(none)
let total = count([a, b, a])
let single = timer(0ms)
let scalar = collect(single, false)
let repeated = timer(0ms)
let items = collect(repeated, true)
let expectedScalar: Timestamp | Failure | [!Timestamp] = await single
let expectedItems: Timestamp | Failure | [!Timestamp] = await [repeated, repeated]
missing == 0 and total == 3 and scalar == expectedScalar and items == expectedItems
