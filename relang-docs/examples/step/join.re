// Step script
let first = dispatch("echo", 7);
let second = dispatch("echo", 3);
let both = first and second;
let (left & right) = wait both catch return;
let price: Int = await left catch return;
let quantity: Int = await right catch return;
price - quantity
// Event: 100 start echo(7) echo(3) wait=join(0,1)
// Event: 150 1=3 wait=join(0,1)
// Event: 200 0=7 result=4
