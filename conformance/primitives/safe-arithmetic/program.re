let big = Int.parse(s: "18446744073709551615") +? 1;
let zero = 7 /? 0;
let remainder = -7 %? 3;
let delta = -? (1s *? 2);
"$big/$zero/$remainder/$delta"
