type Box { count: Int? }
let item: Box? = Box(42);
item!.count!
// Result: 42
