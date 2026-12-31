signal Approval { id: Int }
let alarm = timer(1s);
let approval = receive<Approval>();
let race = alarm or approval;
await timer(2s);
approval.cancel();
let reply = await approval catch return;
(wait race catch return) == alarm and reply.id == 42
// After 3 resumes: true
