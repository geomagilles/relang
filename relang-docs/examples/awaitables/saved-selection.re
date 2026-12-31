let alarm = timer(1s)
let earlier: !*Timestamp = wait alarm
await timer(2s) catch return
let saved = await earlier catch return
let nested = await wait alarm catch return
saved == nested
// After 2 resumes: true
