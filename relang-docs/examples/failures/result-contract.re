fn required(n: Int | ActionTimedOut): Int = n catch return
required(7)
// Error: RL2001
