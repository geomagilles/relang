fn size() {
    let body = await dispatch("http", 0);
    await dispatch("wait", 1);
    await dispatch("wait", 2);
    return bodySize(body);
}
size();
