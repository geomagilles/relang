let first = timer(1s);
let second = timer(1s);
let alias = first;
let pair = first and second;
let another = first and second;
await pair;
alias == first and first != second and pair != another and pair != first
// After 2 resumes: true
