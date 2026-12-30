signal Approval { id: Int }
fn approvedId(): Int | Failure {
    let reply = await receive<Approval>() catch return;
    reply.id
}
approvedId()
// After resume: 42
