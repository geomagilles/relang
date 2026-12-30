fn total() {
    let a = request("echo", 7, 1, 5s);
    let b = request("echo", 3, 1, 5s);
    let (price & quantity) = await (a and b) catch return;
    price * quantity
}
total()
// After 2 resumes: 21
