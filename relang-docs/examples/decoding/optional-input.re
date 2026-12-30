type Input { quantity: Int? }
fn read(data: Json): Int {
    let line = data as? Input;
    if line == none { return -1; }
    line.quantity ?? 1
}
(read(json("{}")) & read({ "quantity": "two" }))
// Result: (1 & -1)
