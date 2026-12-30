let delay: Duration = await request("echo", 1ms, 1, 5s);
await timer(delay);
1
// After 2 resumes: 1
