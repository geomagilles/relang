type Line { quantity: Int = 1 }
let local = Line();
let external = json("{}") as? Line;
(local.quantity & external == none)
// Result: (1 & true)
