type Entry { values: Map<Int, Int?> }
let a = Entry({ 9007199254740992: 1, 9007199254740993: none });
let b = Entry({ 9007199254740993: none, 9007199254740992: 1 });
let c = Entry({ 9007199254740992: 1 });
let equal = [(a & 1)] == [(b & 1)];
let missing = a == c;
let first: Int | Float = 42;
let second: Float | Int = 42.0;
let variant = first == second;
let order = true == 1 < 2;
let nan = 0.0 / 0.0;
let row = [nan];
let reflexive = row == row;
let exact = json("1.00000000000000001") != json("1");
"$equal/$missing/$variant/$order/$reflexive/$exact"
