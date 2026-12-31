let stock = request("stock", 1, 1, 5s)
let selected = wait stock
let original = stock.failure()!
let direct: !Int = await stock
let stored: !Int = await selected
match (direct & stored) {
    (a: Failure & b: Failure) -> a.meta.id == original.meta.id and b.meta.id == original.meta.id,
    _ -> false
}
// After resume: true
