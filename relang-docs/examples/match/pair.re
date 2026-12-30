let item = (7 & ("apples" & true));
match item {
    (n: Int & (name: String & true)) -> "$n $name",
    _ -> "unavailable"
}
// Result: 7 apples
