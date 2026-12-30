let stock = request("stock", 1, 1, 5s);
await stock;
stock.failure()!.meta.id
// Error: RL2010
