let first = request("echo", 20, 1, 10s)
let other = request("echo", 22, 1, 10s)
var evaluations = 0
let selected = wait (if evaluations == 0 { evaluations += 1; first } else { other })
let b: Int = await other catch return
let saved = selected catch return
let a: Int = await selected catch return
if saved == first and saved != other and evaluations == 1 { a + b } else { 0 }
