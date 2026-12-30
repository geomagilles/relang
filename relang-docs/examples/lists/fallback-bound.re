let start: Int? = none;
let end: !Int = 2;
let scores = [10, 20, 30];
scores[(start ?? 0)..(end catch 1)] == [10, 20]
// Result: true
