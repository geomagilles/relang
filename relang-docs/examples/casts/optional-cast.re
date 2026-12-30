type Count = Int
let reading: Float? = 42.0;
let missing: Float? = none;
(reading as? Count & 1.5 as? Count & missing as? Count)
// Result: ((42 & none) & none)
