type Wide { n: Int }
type Narrow { n: Int }
fn mixed(xs: [Int | Float]): [Int | Float] = xs;
let numbers = mixed(xs: [1.0, 2]);
let record = if false { Wide { n: 1 } } else { Narrow { n: 2 } };
let handle = if false { timer(1s) } else { resolved(2) };
let result = await handle;
"${numbers}/${record.n}/${result}"
