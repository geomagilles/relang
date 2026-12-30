// Step script
let quantity = dispatch("echo", 3);
let price = dispatch("echo", 7);
let count: Int = await quantity;
let each: Int = await price;
count * each
// Event: 100 start echo(3) echo(7) wait=0
// Event: 200 0=3 wait=1
// Event: 300 1=7 result=21
