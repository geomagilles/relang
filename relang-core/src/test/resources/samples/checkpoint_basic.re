// Basic checkpoint/resume at a timer wait
fn process(x: Int): Int {
    let result = x * 2;
    await timer(0ms);
    result + 10
}

let output = process(5);
output
