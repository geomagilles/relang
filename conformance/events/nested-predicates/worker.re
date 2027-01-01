fn fetch(n: Int): !Int = await request("echo", n, 1, 10s)
var visited = 0
let kept = [10, 20].filter { base ->
    [1, 2, 3].any {
        let n = base + it
        visited = visited * 100 + n
        let reply = fetch(n) catch return
        reply == 12
    }
}
if kept == [10] and visited == 1112212223 { 5 } else { 0 }
