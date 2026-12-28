fn positive(n: Int): Bool = n > 0;
var values = [];
values = ["wrong"];
values.any { positive(it) }
