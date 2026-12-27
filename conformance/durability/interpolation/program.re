fn second(): Int { checkpoint; return 2; }
let effects = 0;
"${if true { effects = effects + 1; effects } else { 0 }} + ${second()} = ${effects + 2}, count=$effects"
