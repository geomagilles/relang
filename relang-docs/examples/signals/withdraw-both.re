// Step script
signal Approval { approved: Bool, reviewer: String }

let approval = receive<Approval>()
let cutoff = timer(24h)
let decision = approval or cutoff
await timer(1ms)
approval.cancel()
cutoff.cancel()
match await decision {
    f: OrFailed -> "both failed",
    _ -> "unexpected"
}
// Event: 0 start timer(86400000) timer(1) receive(Approval) wait=timer1
// Event: 1 fire=1@1 result=both failed
