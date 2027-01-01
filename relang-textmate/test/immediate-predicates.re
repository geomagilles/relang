let kept = [1, 2].filter { it > 1 }; let first = kept.find { it == 2 }; let some = kept.any { it == 2 }; let every = kept.all { it > 0 }
