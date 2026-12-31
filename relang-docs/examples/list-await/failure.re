let b = request("stock", 1, 1, 5s);
let a = request("echo", 7, 1, 5s);
let results: [!Int] = await [a, a, b];
let price = results[0] catch 0;
let copy = results[1] catch 0;
let stock = results[2] catch 0;
(price & copy & stock)
// After 2 resumes: ((7 & 7) & 0)
