let stock: Int | Failure = await request("stock", 1, 1, 5s);
[stock]
// After resume: Root COMPLETED [ActionFailed]
