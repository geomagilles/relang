fn display(price: Int?): String {
    if price == none { return "pending"; }
    "$price"
}
(display(0) & display(none))
// Result: (0 & pending)
