let primary = request("stock", 1, 1, 5s);
let fallback = request("echo", 7, 1, 5s);
let winner = await (primary or fallback);
(primary.hasFailed() & winner)
// After 2 resumes: (true & 7)
