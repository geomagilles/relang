type Source = *Timestamp | (*Timestamp & *Timestamp) | [*Timestamp]
fn start() = timer(0ms)

let task = start()
let other = start()
let handles = [task, other]
let extracted: Awaitable<Timestamp, *Timestamp> = handles[0]
let alias = extracted as Awaitable<Timestamp, *Timestamp>
let hidden: *Timestamp = alias
let same: Source = hidden
let distinct: Source = other
let pair: Source = (task & other)
let list: Source = handles
let present: *Timestamp? = hidden
let absent: *Timestamp? = none
let id = task.id
let created = task.createdAt
let pending = not (task.isResolved()) and not (task.hasSucceeded()) and not (task.hasFailed())
let earlier = task.value()
let stamp = task.resolvedAt()
let reply = await hidden catch return
let fresh = task.isResolved() and task.hasSucceeded() and not (task.hasFailed())
let metadata = alias.id == id and hidden.createdAt == created and other.id != id
let observed = earlier == none and stamp == none and task.resolvedAt() != none and task.failure() == none
let equal = same == task and not (task != same) and alias == hidden and present == task and not (task != present)
let different = distinct != task and not (task == distinct) and absent != task and not (task == absent)
let nested = pair != task and not (task == pair) and list != task and not (task == list)
pending and fresh and metadata and observed and task.value()! == reply and equal and different and nested
