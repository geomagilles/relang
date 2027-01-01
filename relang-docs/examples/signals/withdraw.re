// Step script
signal Approval { approved: Bool, reviewer: String }

let first = receive<Approval>()
let second = receive<Approval>()
await first
second.cancel()
let next = await receive<Approval>() catch return
next.reviewer
// Event: 100 start receive(Approval) receive(Approval) wait=receive0
// Event: 101 accept=A={"$type":"Approval","approved":true,"reviewer":"Sam"} ack=A wait=receive0
// Event: 102 accept=B={"$type":"Approval","approved":false,"reviewer":"Max"} ack=B wait=receive0
// Event: 103 match=A@0 receive(Approval) wait=receive2
// Event: 104 match=B@2 result=Max
