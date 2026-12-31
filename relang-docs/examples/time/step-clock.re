// Step script
let saved = now()
let first = timer(1m)
let fired = await first catch return
let resumed = now()
let past = timer(at: saved)
let again = await first catch return
let pending = not past.isResolved()
let last = await past catch return
pending and fired == saved + 61s and again == fired and resumed == saved + 62s
    and last == saved + 63s and now() == last
// Event: 1000 start timer(61000) wait=timer0
// Event: 63000 fire=0@62000 timer(1000) wait=timer1
// Event: 64000 fire=1@64000 result=true
