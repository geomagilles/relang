type Item { value: Int? }
type Batch { items: [Item] }
let source = json("{\"items\":[{\"value\":1.00000000000000001}]}");
source as Batch
