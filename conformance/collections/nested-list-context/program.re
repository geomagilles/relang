fn load(keep: Bool, value: Int | Failure) {
    let n = value catch return;
    if keep { return [n] }
    return []
}
fn pair(keep: Bool) {
    if keep { return ([1] & 1) }
    return ([] & 2)
}
fn rows(keep: Bool) = if keep { [[1]] } else { [[]] }
let (items & n) = pair(false);
let a = items.append(n)[0];
let b = rows(false)[0].append(3)[0];
let c = match load(false, 1) {
    is Failure -> 0,
    _ -> 4
};
var sum = 0;
for row in [[1], []] { sum = sum + (row?[0] ?? 5) }
"$a/$b/$c/$sum"
