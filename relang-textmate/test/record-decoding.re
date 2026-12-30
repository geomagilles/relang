type User { id: Int, name: String? } let raw: Json = { "id": 7, "name": "😀" }; let candidate = raw as? User; let decoded = raw as User; (candidate & decoded)
