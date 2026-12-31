let primary = request("echo", 21, 1, 5s);
let backup = request("echo", 22, 1, 5s);
let race = primary or backup;
let reply = await race catch return;
race.cancel();
reply
// After resume: 21
