signal Approval { id: Int }
fn nextApproval(): !Bool {
    let alarm = timer(1s);
    let old = receive<Approval>();
    await alarm;
    let duplicate = receive<Approval>();
    [old, duplicate].cancel();
    let reply = await receive<Approval>() catch return;
    old.hasFailed() and duplicate.hasFailed() and reply.id == 42
}
nextApproval()
// After 2 resumes: true
