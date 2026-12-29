type Item { rank: Int }

fn positive(n: Int): Bool = n > 0;
fn empty(values: [Int]): Bool = not (values.any { true });
fn yes() { let t = timer(0ms); await t; t.isResolved() }

fn first() {
    var values = [];
    values = [7];
    values.find { yes() }
}

var values = [];
let before = values.any { positive(it) };
let literal = [].any { positive(it) };
values = [1, 2];
let any = values.any { positive(it) };
let all = values.all { item -> positive(item) };
let found: Int? = values.find { yes() };
let fromFirst: Int? = first();
let nested = [[]].any { item -> empty(item) };
let host = [if yes() { 3 } else { await request("echo", 3, 1, 1h) }];
let legacy = host.any { positive(it) };
let known = [4].any { positive(it) };
var records = [];
records = [Item { rank: 5 }];
let field = records.any { positive(it.rank) };
"$before, $literal, $any, $all, $found, $fromFirst, $nested, $legacy, $known, $field"
