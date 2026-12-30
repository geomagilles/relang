type Item { quantity: Int }
fn items(): [Item] = [Item(quantity: 3)]
items().any { item -> item.quantity as Float > 2.5 }
// Result: true
