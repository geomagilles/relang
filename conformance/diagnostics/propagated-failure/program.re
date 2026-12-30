fn load(flag: Bool): Int | Failure = if flag { 1 } else { 42 };
fn run(): Int = load(true)!;
run()
