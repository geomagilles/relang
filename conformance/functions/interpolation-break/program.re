fn exitLoop() {
    while true { "${if true { break; 0 } else { 0 }}" }
    42
}
fn checked(): Int = exitLoop();
fn exitAfterLeftOperand(ready: Bool) {
    while true { "${ready and (if true { break; true } else { false })}" }
    42
}
fn checkedOperand(): Int = exitAfterLeftOperand(true);
checked() + checkedOperand()
