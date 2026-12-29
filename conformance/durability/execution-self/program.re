fn identity(): String = self.id
fn restored(): String { await timer(0ms); return identity(); }
let started: Timestamp = self.createdAt;
let parent: String? = self.parentId;
let same = self.id == restored();
same and started == self.createdAt and parent == none and self.parentId == none
