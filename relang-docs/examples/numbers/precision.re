let exact = 9_223_372_036_854_775_807 + 1;
let fraction = 25e-2;
(exact & fraction)
// Result: (9223372036854775808 & 0.25)
