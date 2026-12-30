let counts: [Int] = await request("echo", [7, 9], 1, 5s);
counts[0] + counts[1]
// After resume: 16
