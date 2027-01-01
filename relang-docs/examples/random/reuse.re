fn choose(sample: Float = random()): Bool = sample < 0.25
let sample = random()
let selected = choose(sample)
await timer(1ms)
selected == choose(sample)
// After resume: true
