fn f(n: Int): !Int = 1 / n
f(0) catch { f -> 42 }
