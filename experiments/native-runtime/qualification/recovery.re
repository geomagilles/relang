fn pair(n: Int) {
    let a = dispatch("first", n);
    let b = dispatch("second", n);
    let x = await a;
    let y = await b;
    return x + y;
}
fn total() {
    let sum = 0;
    for i in 0..3 {
        sum = sum + pair(i);
    }
    return sum;
}
total();
