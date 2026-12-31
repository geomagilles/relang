let a = request("echo", 7, 1, 5s);
let b = request("echo", 3, 1, 5s);
a.cancel();
let results: [!Int] = await [a, a, b];
match (results[0] & results[1]) {
    (x: ActionCanceled & y: ActionCanceled) ->
        x.meta.id == y.meta.id and (results[2] catch 0) == 3,
    _ -> false
}
// After resume: true
