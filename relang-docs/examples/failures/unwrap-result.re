fn recover(reply: !Int?): Int = reply! catch 0
let reply: !Int? = await request("stock", 1, 1, 5s);
recover(reply)
// After resume: 0
