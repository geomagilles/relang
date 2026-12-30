type Reading { amount: (Float?)? } let icon = "😀"; let reading: Reading? = none; let score = reading?.amount; let total = score as? Int ?? 0; total
