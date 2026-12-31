let a = timer(0ms)
let b = timer(0ms)
let empty: [*Timestamp] = []
let immediate = await empty
let expected: [!Timestamp] = []
var evaluations = 0
let results = await (if a != b {
    evaluations = evaluations + 1
    [a, a, b]
} else { [b] })
let first = results[0] catch return
let copy = results[1] catch return
let last = results[2] catch return
evaluations == 1 and immediate == expected and first == copy and first == (await a catch return) and last == (await b catch return)
