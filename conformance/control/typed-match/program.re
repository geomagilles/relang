sealed type Decision = Approved | Declined
type Approved: Decision {}
type Declined: Decision { reason: String }
type Outcome = Decision | Declined
fn describe(value: Outcome?): String = match value {
    none -> "missing",
    is Declined -> value.reason,
    is Decision -> "ok"
}
let choice: Decision = Declined("later");
let denied = choice is not Approved;
let result = match (choice & (1 & true)) {
    (is Approved & _) -> "approved",
    (d: Declined & (n: Int & true)) -> "${d.reason}/$n",
    _ -> "other"
};
"$denied/$result/${describe(Approved())}/${describe(none)}/${describe(choice)}"
