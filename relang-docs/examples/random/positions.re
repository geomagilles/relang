// Step script
fn later(): Float {
    await timer(1ms)
    random()
}
let (first & second) = (random() & later())
first == 0.5902142406450034 and second == 0.5658991535316757
// Event: 100 start timer(101) wait=timer0
// Event: 101 fire=0@101 result=true
