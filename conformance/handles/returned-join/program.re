fn pair() = resolved(1) and resolved(2)
fn both() = pair() and pair()
let three = pair() and resolved(3);
let first = await three;
let four = await both();
let a = resolved(1) and resolved(2);
let b = if 1 == 1 { a } else { a };
let branch = await (b and resolved(3));
let race = (resolved(1) and resolved(2)) or (resolved(3) and resolved(4));
let nested = await (race and resolved(5));
"$first/${three.data()}/$four/$branch/$nested"
