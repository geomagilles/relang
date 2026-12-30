fn read(): !Int {
    (await request("primary", 1, 1, 1ms))!;
    9
}
fn backup(): Int {
    await timer(0ms);
    2
}
40 + (read() catch backup())
