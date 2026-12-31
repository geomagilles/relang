let first = request("echo", 20, 1, 10s)
let other = request("echo", 22, 1, 10s)
let race = first or other
let both = first and other
let selected = wait race catch return
let won: Int = await race catch return
let (x & y) = await both catch return
let saved = wait race catch return
let left: Int = x
let right: Int = y
let matches = if selected == first { won == left } else { selected == other and won == right }
if matches and saved == selected { left + right } else { 0 }
