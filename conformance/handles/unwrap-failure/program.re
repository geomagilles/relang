fn get(): !(Int?) = await request("stock", 1, 1, 1ms)
let reply = get()
reply! catch { f -> if f is ActionTimedOut { 42 } else { 0 } }
