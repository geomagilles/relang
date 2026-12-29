fn right(): Int { await timer(0ms); return 1; }
var count = 0;
let empty = Int.parse("x") +? right();
let large = Int.parse("18446744073709551615") +? if true {
    count = count + 1;
    right()
} else { 0 };
"$empty/$large/$count"
