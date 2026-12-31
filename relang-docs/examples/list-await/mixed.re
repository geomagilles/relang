signal Approval { id: Int }
let approval = receive<Approval>();
let alarm = timer(1s);
let visible = [approval, alarm];
let hidden: *Timestamp = alarm;
let merged = [approval, hidden];
let selected = wait visible[1] catch return;
let outcomes = await merged;
match outcomes[0] {
    reply: Approval -> reply.id == 42 and selected == alarm,
    _ -> false
}
// After 2 resumes: true
