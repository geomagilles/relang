let stock = request("stock", 1, 1, 5s);
await stock;
stock.failure()!.meta.sourceId == stock.id
// After resume: true
