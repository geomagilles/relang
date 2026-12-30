var visits = 0;
for i in 3..3 { visits = visits + 1; }
for i in 3..=3 { visits = visits + 1; }
for i in 4..1 { visits = visits + 1; }
visits
// Result: 1
