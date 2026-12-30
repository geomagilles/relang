type Batch { prices: [Float] }
let sent = Batch(prices: [7.0, 3.5]);
let reply: Batch = await request("echo", sent, 1, 5s);
reply.prices[1]
// After resume: 3.5
