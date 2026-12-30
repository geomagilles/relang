type Reading { count: Int, level: Float }
let data = json("{\"count\":1e3,\"level\":1e400}");
let reading = data as Reading;
reading.count == 1000 and reading.level > 1e300
// Result: true
