fn exactIf(): Int { if true { 2 } else { false } }
fn exactMatch(): Int { match { true -> 3, _ -> false } }
fn exactInitializer(): Int { let value = if true { 4 } else { false }; }
fn terminalInitializer(): Int {
    let value = if true { return 5 } else { false };
}
fn unchangedRead(): Int {
    let value = if true { 1 } else { false };
    if true {
        let value = if true { 1 } else { "a" };
        value = "shadowed";
    }
    value + 1
}

fn rangeTotal(): Int {
    let total = 0;
    for i in 0..2 {
        let value = if true { 1 } else { "a" };
        total = total + value;
        value = "b";
    }
    total
}

fn whileTotal(): Int {
    let total = 0;
    let i = 0;
    while i < 2 {
        let value = if true { 1 } else { "a" };
        total = total + value;
        value = "b";
        i = i + 1;
    }
    total
}

let text = if true { 1 } else { "a" };
text = "b";
let optional = if true { 1 } else { none };
optional = none;
let matched = match { true -> 1, _ -> "a" };
matched = "z";
let skippedGuard = match { false -> "a", _ -> 1 };
skippedGuard = "y";
let inverse = if false { 1 } else { "a" };
inverse = 6;

let nested = ((if true { if true { 1 } else { none } } else { "a" }));
nested = none;
let values = [[if true { 1 } else { "a" }]];
values = [["b"]];
let prewrite = if true { 10 } else { "a" };
let original: Int = prewrite;
prewrite = "after";
let rhs = if true { 1 } else { "a" };
rhs = rhs + 1;
let embedded = if true { 1 } else { "a" };
let replacement = "inside";
"${if true { embedded = replacement; 0 } else { 0 }}";

let opaqueSkipped = if true { 7 } else { await resolved("opaque") };
let exact: Int = opaqueSkipped;
let dynamic = if true { await resolved(8) } else { 9 };
let validated: Int = dynamic;

let bindings = "$text, $optional, $matched, $skippedGuard, $inverse, $nested, $values, $original/$prewrite, $embedded";
let precise = "${exactIf()}, ${exactMatch()}, ${exactInitializer()}, ${terminalInitializer()}, ${unchangedRead()}, $exact, $validated";
let writes = "$rhs, ${rangeTotal()}, ${whileTotal()}";
"$bindings, $precise, $writes"
