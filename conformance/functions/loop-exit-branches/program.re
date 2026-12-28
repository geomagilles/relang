fn ifBreak(): Int {
    var total = 0;
    for i in 0..5 {
        let item: Int = if i == 3 { break } else { i };
        total = total + item;
    }
    total
}
fn ifContinue(): Int {
    var total = 0;
    for i in 0..5 {
        let item = if i == 3 { continue } else { i };
        total = total + item;
    }
    total
}
fn matchBreak(): Int {
    var total = 0;
    for i in 0..5 {
        let item: Int = match i { 3 -> { break }, _ -> i };
        total = total + item;
    }
    total
}
fn matchContinue(): Int {
    var total = 0;
    for i in 0..5 {
        let item: Int = match i { 3 -> { continue }, _ -> i };
        total = total + item;
    }
    total
}
"${ifBreak()} ${ifContinue()} ${matchBreak()} ${matchContinue()}"
