type Box { item: Int? }
fn load(task: *Timestamp?): !(Box?) {
    await task! catch return
    Box(2)
}
let task: *Timestamp? = timer(0ms)
40 + (load(task) catch return)!.item!
