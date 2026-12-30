fn choose(value: !(Int?)): !Int {
    let present = value catch return;
    present ?? 7
}
let reply: !(Int?) = await request("stock", 1, 1, 5s);
(choose(none) & choose(0) & choose(reply) is Failure)
// After resume: ((7 & 0) & true)
