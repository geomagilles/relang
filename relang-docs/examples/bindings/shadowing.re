let count = 10;
let updated = if true {
    var count = count;
    count = count + 1;
    count
} else { 0 };
"$count, $updated"
// Result: 10, 11
