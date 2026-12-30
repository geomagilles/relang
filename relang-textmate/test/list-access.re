type Item { name: String } let smile = "😀"; let items: [Item]? = none; let part = items?[0..=1]; let label = part?[-1]?.name ?? "empty"; let head = [10].append(20)[..1]; (label & head)
