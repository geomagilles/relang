fn responseSize() {
    let body = await pending();
    await pending();
    await pending();
    return bodySize(body);
}
let n = responseSize();
await pending();
await pending();
n;
