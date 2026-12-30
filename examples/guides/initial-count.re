fn initialCount() = if true { 1 } else { none }
var count: Int? = initialCount();
count = none;
"$count"
// Result: none
