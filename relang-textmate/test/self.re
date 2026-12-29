type Item { id: Int } fn read(self: Item): Int = self.id; (self.id & self.parentId & self.createdAt & read(Item { id: 42 }))
