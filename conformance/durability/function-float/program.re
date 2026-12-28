fn delayed(n: Int): Float {
    checkpoint;
    return n as Float;
}

fn divide(numerator: Float, denominator: Float): Float & Float & Float =
    numerator & denominator & (numerator / denominator);

divide(7.0, denominator: delayed(2));
