fn process(x: Int): Int {
    var result = x * 2;
    await timer(0ms);
    result = result + 10;
    return result;
}

let output = process(5);
output
