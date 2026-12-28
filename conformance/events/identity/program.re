fn owner() = self.id
let id = owner();
let created = self.createdAt;
let reply: Int | Failure = await dispatch("echo", 12);
let value = reply!;
if id == owner() and created == self.createdAt and self.parentId == none { value } else { 0 }
