for n in [1, 2] {
    [1].any { if it == n { break; true } else { false } }
}
// Error: RL2017
