fn read(): Float { await timer(0ms); return 1e30; }
let rounded = 9007199254740993 as Float;
let exact = read() as Int;
await timer(0ms);
let back = rounded as? Int;
"$exact/$back"
