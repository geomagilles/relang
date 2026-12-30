fn owner() = self.id
let id = owner();
let created = self.createdAt;
let value: Int = await request("echo", 12, 1, 10s) catch return;
if id == owner() and created == self.createdAt and self.parentId == none { value } else { 0 }
