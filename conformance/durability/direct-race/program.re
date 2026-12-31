let a = timer(0ms)
let b = timer(0ms)
let c = timer(0ms)
let first = a or b or a
let nested = first or c
let selected = wait nested catch return
let winner = wait first catch return
let t = await first catch return
let loser = await b catch return
let later = await c catch return
let original = wait (c or b or a) catch return
let saved = wait nested catch return
selected == first and saved == first and winner == a and original == a and t == (await a catch return) and b.hasSucceeded() and c.hasSucceeded()
