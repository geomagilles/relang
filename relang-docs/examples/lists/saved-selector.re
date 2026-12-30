fn upper(): Int {
    await timer(0ms);
    return 2
}
let low: Int? = none;
let scores = [10, 20];
scores?[low..upper()]?[0] ?? 7
// After resume: 7
