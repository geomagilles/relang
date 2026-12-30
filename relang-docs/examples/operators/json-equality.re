let one = json("1.0") == json("1e0");
let more = json("1.00000000000000001") != json("1");
one and more
// Result: true
