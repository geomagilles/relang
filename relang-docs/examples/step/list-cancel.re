// Step script
let a = dispatch("echo", 7);
let b = dispatch("echo", 3);
a.cancel();
let results: [!Int] = await [a, a, b];
match (results[0] & results[1]) {
    (x: ActionCanceled & y: ActionCanceled) ->
        x.meta.id == y.meta.id and (results[2] catch 0) == 3,
    _ -> false
}
// Event: 100 start echo(3) wait=0
// Event: 200 0=3 result=true
