sealed type S = A | C
type A: S { n: Int }
type C: S { m: Int }
fn f(k: Int): S? = match k { 0 -> none, 1 -> A(n: 1), _ -> C(m: 2) };
f(2)
