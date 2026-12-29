fn second(): Int { await timer(0ms); return 2; }
var effects = 0;
"${if true { effects = effects + 1; effects } else { 0 }} + ${second()} = ${effects + 2}, count=$effects"
