signal Approval { id: Int }
fn approvedId(): Int | Failure {
    let reply = (await receive<Approval>())!;
    reply.id
}
approvedId()
// After resume: 42
