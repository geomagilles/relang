let quote = request(name: "echo", argument: 10, attempts: 1, timeout: 2s);
let reply: Int | Failure = await quote;
match reply { price: Int -> price, _ -> 0 }
// After resume: 10
