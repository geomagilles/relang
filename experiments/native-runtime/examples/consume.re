fn responseSize() {
    let body = await dispatch("body", 0);
    return bodySize(body);
}
let n = responseSize();
await dispatch("advance", 1);
n;
