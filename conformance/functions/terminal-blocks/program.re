fn fromLoop(): Int { while ((true)) { while true { break; } return 42; } }
fn fromBranch(): Int { if ((true)) { return 42; } }
fromLoop() + fromBranch()
