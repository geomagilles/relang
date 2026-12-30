let values = [1, 2, 3];
values.any { n -> n > 2 } and values.all { it > 0 }
// Result: true
