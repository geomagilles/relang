fn required(n: !Int): !Int {
    n catch return 0
}
required(7)
// Error: RL1002
