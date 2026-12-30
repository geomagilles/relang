fn owner() = self.id
let id = owner();
let created = self.createdAt;
let value: Int = await dispatch("echo", 12) catch return;
if id == owner() and created == self.createdAt and self.parentId == none { value } else { 0 }
