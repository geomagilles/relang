fn load(): !Int? = none
fn read(): !Int? {
    load() catch { f -> await timer(0ms); f } catch { g -> await timer(0ms); return g }
}
(read() catch 0) ?? 42
