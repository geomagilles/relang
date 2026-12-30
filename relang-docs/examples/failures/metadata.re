fn forward(value: !Int): !Int = value catch { f -> return f }
let stock = request("stock", 1, 1, 5s);
let outcome: !Int = await stock;
match (forward(outcome) & stock.failure()) {
    (f: Failure & original: Failure) -> f.meta.id == original.meta.id
        and f.meta.sourceId == stock.id
        and f.meta.execution.executionId == self.id,
    _ -> false
}
// After resume: true
