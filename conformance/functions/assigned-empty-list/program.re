fn pass(values: [Int]): [Int] = values;
fn inferred(keep: Bool, item: Int = if keep { 3 } else { return []; }) {
    var values = [];
    values = [item];
    if keep { return values; }
    []
}
var direct = [];
direct = [1];
var loopAssigned = [];
let beforeLoop = loopAssigned;
for i in 0..3 { loopAssigned = [i] }
var reset = [];
reset = [4];
reset = [];
await timer(0ms);
let fromDirect: [Int] = direct;
let fromLoop = pass(loopAssigned);
let fromBeforeLoop = pass(beforeLoop);
let fromInferred: [Int] = inferred(true);
let fromInferredEmpty: [Int] = inferred(false, item: 4);
let fromDefaultExit: [Int] = inferred(false);
let fromReset: [Int] = reset;
"${fromDirect} ${fromLoop} ${fromBeforeLoop} ${fromInferred} ${fromInferredEmpty} ${fromDefaultExit} ${fromReset}"
