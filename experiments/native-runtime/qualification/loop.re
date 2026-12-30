let n = 0;
for i in 0..25 {
    for j in 0..20 {
        n = n + (await dispatch("left", n));
        n = n + (await dispatch("right", n));
    }
}
n;
