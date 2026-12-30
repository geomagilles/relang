fn amount(): !Int? = none
let default = 5;
(amount() catch default) ?? 42
// Result: 42
