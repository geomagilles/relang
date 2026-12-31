let alarm = timer(1s)
let selected = wait alarm catch return
let fired = await selected catch return
let direct = await alarm catch return
selected == alarm and fired == direct
// After resume: true
