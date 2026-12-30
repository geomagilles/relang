fn load(): !Int {
    await request("primary", 1, 1, 1ms) catch return;
    9
}
fn recover(): Int {
    var expected = "";
    let outcome = load()
    40 + (outcome
        catch { original ->
            expected = original.meta.id;
            let alias = original;
            await timer(0ms);
            alias
        }
        catch { retried ->
            await timer(0ms);
            if expected == retried.meta.id { 2 } else { 0 }
        })
}
recover()
