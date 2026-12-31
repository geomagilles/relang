type Choice = *Timestamp | (*Timestamp & *Timestamp) | [*Timestamp]
fn matches(choice: Choice, alarm: *Timestamp) = choice == alarm

let alarm = timer(1s);
let present: *Timestamp? = alarm;
let missing: *Timestamp? = none;
await alarm;
matches(alarm, alarm) and not matches((alarm & alarm), alarm)
    and not matches([alarm], alarm) and present == alarm and missing != alarm
// After resume: true
