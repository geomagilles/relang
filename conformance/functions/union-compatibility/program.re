type Wide { n: Int }
type Narrow { n: Int }
fn mixed(xs: [Int | Float]): [Int | Float] = xs;
let numbers = mixed(xs: [1.0, 2]);
let record = if false { Wide { n: 1 } } else { Narrow { n: 2 } };
let handle = if false { request("echo", 2, 1, 1h) } else { timer(0ms) };
let result = await handle;
let same = "$result" == "${handle.data()}";
"${numbers}/${record.n}/$same"
