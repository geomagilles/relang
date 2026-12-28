type Item { rank: Int }

fn positive(n: Int): Bool = n > 0;
fn empty(values: [Int]): Bool = not (values.any { true });
fn yes() = await resolved(true);

fn first() {
    let values = [];
    values = [7];
    values.find { yes() }
}

let values = [];
let before = values.any { positive(it) };
let literal = [].any { positive(it) };
values = [1, 2];
let any = values.any { positive(it) };
let all = values.all { item -> positive(item) };
let found: Int? = values.find { yes() };
let fromFirst: Int? = first();
let nested = [[]].any { item -> empty(item) };
let host = [await resolved(3)];
let legacy = host.any { positive(it) };
let known = [4].any { positive(it) };
let records = [];
records = [Item { rank: 5 }];
let field = records.any { positive(it.rank) };
"$before, $literal, $any, $all, $found, $fromFirst, $nested, $legacy, $known, $field"
