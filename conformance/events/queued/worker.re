fn echo(value: Int) = request("echo", value, 1, 10s);

let a = echo(7);
let b = echo(5);
let firstReply: !Int = (await a);
let first = firstReply!;
let c = echo(first * 100);
let secondReply: !Int = (await b);
let second = secondReply!;
let thirdReply: !Int = (await c);
let third = thirdReply!;
third + second;
