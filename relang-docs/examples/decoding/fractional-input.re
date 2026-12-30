type Line { count: Int? }
type Order { lines: [Line] }
let data = json("{\"lines\":[{\"count\":1.00000000000000001}]}");
(data as? Order) == none
// Result: true
