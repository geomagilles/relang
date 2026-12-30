let stock = request("stock", 1, 1, 5s);
let reply: !String = await stock;
let source = reply catch { problem ->
    await request("echo", 20, 1, 5s)
    problem.meta.sourceId
}
source == stock.id
// After 2 resumes: true
