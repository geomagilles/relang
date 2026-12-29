type Count = (Int?)?
type Data { count: Count }
type Box { data: Data? }
fn get(box: Box?, backup: Int? = none): Int = box?.data?.count ?? backup ?? 42
fn guarded(x: Count): Int {
    if none == x { return 0 }
    x + 1
}
let off: Bool? = false;
let a = get(Box(Data(0)));
let b = get(Box(), 7);
let c = get(none);
let d = guarded(41);
let e = off ?? true;
"$a/$b/$c/$d/$e"
