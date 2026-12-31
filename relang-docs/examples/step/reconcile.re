// Step script
let started = now()
let first = dispatch("first", 1)
dispatch("second", 1)
let alarm = timer(1ms)
let winner = wait (alarm or first) catch return
winner == alarm and now() == started + 6ms
// Event: 1 start first(1) second(1) timer(2) wait=race(timer0,0)
// Event: 3 fire=0@2 unknown=0,1 ready=timer0
// Event: 5 0=1 unknown=0,1 ready=timer0
// Event: 7 1=1 unknown=1 result=true
