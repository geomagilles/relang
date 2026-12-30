fn page(full: Bool) = if full { ([7] & 1) } else { ([] & 0) }
let (items & count) = page(false);
items.append(count)[0]
// Result: 0
