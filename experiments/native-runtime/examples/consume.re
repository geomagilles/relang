fn responseSize() {
    let body = await pending();
    return bodySize(body);
}
let n = responseSize();
await pending();
n;
