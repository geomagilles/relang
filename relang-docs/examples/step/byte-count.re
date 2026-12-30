// Step script
let size = bodySize(b"abc");
let reply: Int = await dispatch("echo", size);
reply * 2
// Event: 100 start echo(3) wait=0
// Event: 200 0=3 result=6
