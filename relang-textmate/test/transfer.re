signal Update { ids: [Int] } let icon = "😀"; let label = "echo"; let payload = Update([1]); await request(label, payload, 1, 1h)
