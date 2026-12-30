type Row = (Int & String) | (Int & Int)
let row: Row = (7 & "tea");
let (id & label) = row;
match label { s: String -> s, _ -> "unlabeled" }
// Result: tea
