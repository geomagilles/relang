fn load(flag: Bool): Int | Failure = if flag { Failure("boom") } else { 42 };
fn run(): Int = load(true)!;
run()
