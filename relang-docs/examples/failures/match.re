let outcome: Int | Failure = await request("stock", 1, 1, 5s);
match outcome {
    n: Int -> "count $n",
    is ActionFailed -> "inventory offline",
    _ -> "try later"
}
// After resume: inventory offline
