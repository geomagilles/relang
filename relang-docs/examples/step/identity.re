// Step script
let owner = self.id;
let created = self.createdAt;
await dispatch("echo", 1);
owner == self.id and created == self.createdAt and self.parentId == none
// Event: 100 start echo(1) wait=0
// Event: 200 resume wait=0
// Event: 300 0=1 result=true
