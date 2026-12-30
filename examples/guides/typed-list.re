fn describe(status: String): String = status
let status = "offline";
let ok = 1 == 2;
let text: String = if ok { "ok" } else { status };
let xs: [Int] = [1, await request("echo", 2, 1, 5s)];
text == describe(status) and xs.any { it > 1 }
// After resume: true
