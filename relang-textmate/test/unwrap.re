type Box { count: Int? } let icon = "😀"; let item: Box? = Box(42); let total = item!.count!; let candidate: !Int? = total; let outcome = candidate!; outcome
