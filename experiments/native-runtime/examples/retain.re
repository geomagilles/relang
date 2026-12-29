fn responseSize() {
    let body = await dispatch("body", 0);
    await dispatch("advance", 1);
    await dispatch("advance", 2);
    return bodySize(body);
}
let n = responseSize();
await dispatch("advance", 3);
await dispatch("advance", 4);
n;
