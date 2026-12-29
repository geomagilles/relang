fn exactIf(): Int { if true { 2 } else { false } }
fn exactMatch(): Int { match { true -> 3, _ -> false } }
fn exactInitializer(): Int { let value = if true { 4 } else { false }; value }
fn terminalInitializer(): Int {
    let value = if true { return 5 } else { false };
}
fn unchangedRead(): Int {
    let value = if true { 1 } else { false };
    if true {
        var value = if true { 1 } else { "a" };
        value = "shadowed";
    }
    value + 1
}

fn rangeTotal(): Int {
    var total = 0;
    for i in 0..2 {
        var value = if true { 1 } else { "a" };
        total = total + value;
        value = "b";
    }
    total
}

fn whileTotal(): Int {
    var total = 0;
    var i = 0;
    while i < 2 {
        var value = if true { 1 } else { "a" };
        total = total + value;
        value = "b";
        i = i + 1;
    }
    total
}

var text = if true { 1 } else { "a" };
text = "b";
var optional = if true { 1 } else { none };
optional = none;
var matched = match { true -> 1, _ -> "a" };
matched = "z";
var skippedGuard = match { false -> "a", _ -> 1 };
skippedGuard = "y";
var inverse = if false { 1 } else { "a" };
inverse = 6;

var nested = ((if true { if true { 1 } else { none } } else { "a" }));
nested = none;
var values = [[if true { 1 } else { "a" }]];
values = [["b"]];
var prewrite = if true { 10 } else { "a" };
let original: Int = prewrite;
prewrite = "after";
var rhs = if true { 1 } else { "a" };
rhs = rhs + 1;
var embedded = if true { 1 } else { "a" };
let replacement = "inside";
"${if true { embedded = replacement; 0 } else { 0 }}";

let opaqueSkipped = if true { 7 } else { await request("echo", "opaque", 1, 1h) };
let exact: Int = opaqueSkipped;
let done = timer(0ms);
await done;
let dynamic = if done.isResolved() { 8 } else { await request("echo", 9, 1, 1h) };
let validated: Int = dynamic;

let bindings = "$text, $optional, $matched, $skippedGuard, $inverse, $nested, $values, $original/$prewrite, $embedded";
let precise = "${exactIf()}, ${exactMatch()}, ${exactInitializer()}, ${terminalInitializer()}, ${unchangedRead()}, $exact, $validated";
let writes = "$rhs, ${rangeTotal()}, ${whileTotal()}";
"$bindings, $precise, $writes"
