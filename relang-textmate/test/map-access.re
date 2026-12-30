let smile = "😀"; let counts: Map<String, Int>? = none; let score = counts?["a"] ?? 0; let updated = counts?.put("a", 3); let payload = { "score": score }; (updated & payload)
