type Item { value: Int? }
type Batch { items: [Item] }
let bad = json("{\"items\":[{\"value\":1.00000000000000001}]}");
let missing = ({}) as? Batch;
let source: Json? = none;
let absent = source as? Batch;
let invalid = bad as? Batch;
let good = json("{\"items\":[{}, {\"value\":null}]}") as Batch;
invalid == none and absent == none and missing == none and good.items[0].value == none and good.items[1].value == none
