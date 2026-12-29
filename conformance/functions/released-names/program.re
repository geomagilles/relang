fn resolved(n: Int): Int = n + 1;
fn pending(): Int = 40;
fn work(): Int { let checkpoint = resolved(pending()); checkpoint }
work()
