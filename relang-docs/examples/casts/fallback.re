fn seats(input: Float): Int = (input as? Int) ?? 0
(seats(3.0) & seats(3.5))
// Result: (3 & 0)
