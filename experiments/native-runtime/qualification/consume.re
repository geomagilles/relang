fn size() {
    let body = await dispatch("http", 0);
    return bodySize(body);
}
let n = size();
await dispatch("wait", 1);
await dispatch("wait", 2);
n;
