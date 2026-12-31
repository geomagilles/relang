// Step script
let order = dispatch("echo", 42)
let selected = wait order catch return
let price: Int = await selected catch return
price
// Event: 100 start echo(42) wait=0
// Event: 200 0=42 result=42
