fn read(n: Int): Int = await request("echo", n, 1, 5s)
let (price & quantity) = (read(7) & read(3));
price * quantity
// After 2 resumes: 21
