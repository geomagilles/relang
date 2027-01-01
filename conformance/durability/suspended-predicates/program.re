var visited = 0
let kept = [1, 2, 3].filter { limit ->
    [1, 2, 3].any {
        visited += 1
        let alarm = timer(0ms)
        let selected = wait alarm catch return
        await selected catch return
        it == limit and limit < 3
    }
}
if kept == [1, 2] { visited } else { 0 }
