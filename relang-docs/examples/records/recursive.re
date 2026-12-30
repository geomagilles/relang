type Link { value: Int, next: Link? }
let first = Link(1, Link(2));
first.next?.value ?? 0
// Result: 2
