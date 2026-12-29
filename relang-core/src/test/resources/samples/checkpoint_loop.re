// Checkpoint inside a loop at a timer wait
fn sum_with_checkpoints(n: Int): Int {
    var total = 0;
    for i in 1..=n {
        total = total + i;
        await timer(0ms);
    }
    total
}

let result = sum_with_checkpoints(5);
result
