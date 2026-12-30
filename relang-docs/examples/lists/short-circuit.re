let values = [2, 0];
let found = values.find { n -> 8 / n == 4 };
let some = values.any { 8 / it == 4 };
let every = values.all { 8 / it < 4 };
(found & some & every)
// Result: ((2 & true) & false)
