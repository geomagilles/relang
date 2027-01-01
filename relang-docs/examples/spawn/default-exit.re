fn child(x: !Int, n: Int = x catch return) = n
spawn child(1)
// Error: RL2020
