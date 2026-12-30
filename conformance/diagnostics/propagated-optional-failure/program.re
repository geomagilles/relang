fn run(x: Int | Failure?): Int = (x catch return) ?? 0
run(1)
