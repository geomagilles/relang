fn echo(value: Int) = request("echo", value, 1, 10s);
fn collect(): !Int {
    let a = echo(7);
    let b = echo(5);
    let first: Int = await a catch return;
    let c = echo(first * 100);
    let second: Int = await b catch return;
    let third: Int = await c catch return;
    third + second
}
collect()
