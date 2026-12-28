fn fibonacci(n: Int): Int {
    if (n < 2) {
        return n;
    }

    var a = 0;
    var b = 1;
    var i = 2;

    while (i < n + 1) {
        let temp = a + b;
        a = b;
        b = temp;
        i = i + 1;
    }

    return b;
}

let result = fibonacci(10);
result
