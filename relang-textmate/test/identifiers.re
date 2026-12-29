fn pending(): Int { let checkpoint = 1; checkpoint }
fn resolved(n: Int): Int = n
let checkpoint = resolved(pending());
"$checkpoint"
