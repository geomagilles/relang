// Step script
let gate = dispatch("echo", 1);
let order = dispatch("echo", 42);
await gate;
order.cancel();
let receipt: Int = await order;
dispatch("notify", receipt);
receipt
// Event: 100 start echo(1) echo(42) wait=0
// Event: 200 0=1 wait=1
// Event: 300 1=42 notify(42) result=42
