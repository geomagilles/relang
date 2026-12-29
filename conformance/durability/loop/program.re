var total = 0;
for i in 1..=2 { total = total + i; await timer(0ms); }
total;
