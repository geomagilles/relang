let limit: !Int = await request("stock", 1, 1, 5s);
var total = 0;
for i in 1..=(limit catch 3) {
    total += i;
}
total
// After resume: 6
