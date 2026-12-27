fn reserve() {
    let stock = resolved(Failure("out of stock"));
    (await stock)!;
    return 42;
}
reserve()
