var calls = 0
let timers = [timer(0ms)]
let tasks = timers.concurrency(if true {
    calls += 1
    await timer(0ms)
    1
} else { 0 })
await tasks
calls
