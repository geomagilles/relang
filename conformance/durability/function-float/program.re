fn delayed(n: Int): Float {
    await timer(0ms);
    return n as Float;
}

fn divide(numerator: Float, denominator: Float): Float & Float & Float =
    (numerator & denominator & (numerator / denominator));

divide(7.0, denominator: delayed(2));
