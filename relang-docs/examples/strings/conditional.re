let label = "items";
let count = 2;
"$label = ${if count > 0 { count } else { 0 }}"
// Result: items = 2
