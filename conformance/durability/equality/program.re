fn read(): Json { await timer(0ms); return json("1e0") }
let next = 9007199254740993;
let cursor = 9007199254740992.0;
let m: Map<Int, Int> = { 9007199254740992: 1, 9007199254740993: 2 };
let n: Map<Int, Int> = { 9007199254740993: 2, 9007199254740992: 1 };
let raw = json("1.00000000000000001");
let same = json("1.0") == read();
let different = raw != json("1");
let rounded = (next as Float) > cursor;
let precise = next > (cursor as Int);
let maps = m == n;
"$same/$different/$rounded/$precise/$maps"
