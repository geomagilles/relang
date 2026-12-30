type Batch { prices: [Float] }
fn share(t: *Timestamp) = (t & t)
let items = [Batch([1.5, 42.0])];
let pair = share(timer(0ms));
let (left & right) = pair;
await left;
let resolved = right.isResolved();
let price = items[0].prices[1];
"$resolved/$price"
