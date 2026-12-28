fn identity(value: Int): Int = value;

fn logicalNegation(): Int { not (if true { return 1 } else { 0 }) }
fn numericNegation(): Int { -(if true { return 2 } else { false }) }
fn addition(): Int { (if true { return 3 } else { false }) + 1 }
fn waiting(): Int { await (if true { return 4 } else { 0 }) }
fn binding(): Int { let n: Int = if true { return 5 } else { false }; n }
fn argument(): Int { identity(if true { return 6 } else { false }) }
fn rangeBound(): Int {
    for i in 0 .. (if true { return 7 } else { false }) { 0 }
    0
}
fn awaitableRace(): Int { resolved(1) or (if true { return 8 } else { false }) }
fn awaitableJoin(): Int { resolved(1) and (if true { return 9 } else { false }) }
fn logicalLeft(): Int { (if true { return 10 } else { 0 }) or resolved(1) }
fn fieldReceiver(): Int { (if true { return 11 } else { 0 }).value }
fn listItem(): Int { [1, if true { return 12 } else { false }]; 0 }
fn firstListItem(): Int { [if true { return 13 } else { 0 }, false]; 0 }

let unary = "${logicalNegation()} ${numericNegation()} ${addition()} ${waiting()}";
let slots = "${binding()} ${argument()} ${rangeBound()}";
let awaitables = "${awaitableRace()} ${awaitableJoin()}";
let remaining = "${logicalLeft()} ${fieldReceiver()} ${listItem()} ${firstListItem()}";
"$unary $slots $awaitables $remaining"
