let a = request("stock", 1, 1, 5s);
let b = request("stock", 1, 1, 5s);
await a;
await b;
match (a.failure() & b.failure()) {
    (x: Failure & y: Failure) -> x.meta.id != y.meta.id and x != y,
    _ -> false
}
// After 2 resumes: true
