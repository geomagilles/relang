// Step script
let order = dispatch("echo", 42);
order.cancel();
await order;
order.hasFailed()
// Event: 100 start result=true
