fn read(): !Int? = none
fn backup(): Int {
    await timer(0ms);
    0
}
let default = 42;
(read() catch backup()) ?? default
