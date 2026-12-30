let count = 2;
match { count == 0 -> "empty", count == 1 -> "single", _ -> "many" }
// Result: many
