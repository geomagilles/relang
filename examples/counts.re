type Count = Int
fn count(reading: Float?): Count? = reading as? Count
(count(42.0) & count(2.5) & count(none))
// Result: ((42 & none) & none)
