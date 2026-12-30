let next = 9007199254740993;
let cursor = 9007199254740992.0;
let rounded = (next as Float) > cursor;
let exact = next > (cursor as Int);
let grouped = true == 1 < 2;
"$rounded/$exact/$grouped"
// Result: false/true/true
