sealed S
type A: S { n: Int }
type C: S { m: Int }
type Box { item: S }

fn direct(): S = A { n: 1 };
fn block(): S { C { m: 2 } }
fn choose(b: Bool): S = if b { A { n: 3 } } else { C { m: 4 } };
fn take(item: S): S = item;

let k = 1;
let item: S = match k { 0 -> A { n: 5 }, _ -> C { m: 6 } };
let box = Box { item: A { n: 7 } };
let items: [S] = [direct(), block(), choose(false), item, box.item, take(C { m: 8 }), A { n: 9 }];
items
