// Step script
fn delay(): Int {
    await timer(1ms)
    42
}

fn identify(caller: String = self.id, n: Int = delay()): String {
    let expected: String? = caller
    if self.parentId == expected and self.id != caller and n == 42 {
        caller
    } else {
        "unexpected"
    }
}

await spawn identify()
// Event: 100 start timer(101) wait=timer0
// Event: 101 fire=0@101 spawn(identify) wait=0
// Event: 102 child=0 result=job-1
