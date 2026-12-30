fn describe(reply: !String): String = reply catch reply.meta.sourceId
let stock = request("stock", 1, 1, 5s);
let reply: !String = await stock;
describe(reply) == stock.id
// After resume: true
