fn requireCount(): !Int {
    let reply: !Int? = await request("echo", 42, 1, 5s);
    (reply catch return)!
}
requireCount()
// After resume: 42
