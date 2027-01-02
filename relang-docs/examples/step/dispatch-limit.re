// Step script
let tasks = [7, 3, 5].map { dispatch("echo", it) }
tasks.concurrency(2)
await tasks
// Event: 100 start echo(7) echo(3) wait=0
// Event: 150 1=3 echo(5) wait=0
// Event: 200 2=5 wait=0
// Event: 250 0=7 result=[7, 3, 5]
