fn positive(n: Int): Bool = n > 0;
let values = [];
values = ["wrong"];
values.any { positive(it) }
