fn fetch(value: Int): !Int = await request("echo", value, 1, 10s)
fn load(value: Int = fetch(4) catch fetch(14) catch 0): Int = value

fn left(depth: Int): Int {
    if depth == 0 { return load() }
    depth + right(depth - 1)
}

fn right(depth: Int): Int {
    10 * depth + left(depth - 1) + (fetch(16) catch 0)
}

load(10) + left(2)
