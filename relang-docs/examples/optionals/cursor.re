type Cursor { index: Int, started: Bool }
fn next(cursor: Cursor): Int =
    if cursor.started { cursor.index + 1 } else { 0 };
let fresh = Cursor(index: 0, started: false);
let firstDone = Cursor(index: 0, started: true);
(next(fresh) & next(firstDone))
// Result: (0 & 1)
