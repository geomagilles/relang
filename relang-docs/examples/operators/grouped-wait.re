let stock = request("stock", 1, 1, 5s);
let total: Int = 3 + (await stock catch 0);
total
// After resume: 3
