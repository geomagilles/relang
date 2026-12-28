fn process(x: Int): Int {
    var result = x * 2;
    checkpoint;
    result = result + 10;
    return result;
}

let output = process(5);
output
