fn values(xs: [Int]?) = xs ?? []
fn choose(flag: Bool) {
    if flag { return [1] }
    return []
}
fn select(flag: Bool) = match { flag -> [2], _ -> [] }
fn branch(flag: Bool) = if flag { [] } else { [3] }
let a = values(none).append(4)[0];
let b = choose(false).append(5)[0];
let c = select(false).append(6)[0];
let d = branch(true).append(7)[0];
"$a/$b/$c/$d"
