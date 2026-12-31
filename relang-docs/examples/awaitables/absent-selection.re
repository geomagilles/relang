let absent: *Timestamp? = none
let missing = await absent catch return
let query = request("echo", none, 1, 5s)
let selected = wait query catch return
let reply: Int? = await selected catch return
missing == none and selected == query and reply == none
// After resume: true
