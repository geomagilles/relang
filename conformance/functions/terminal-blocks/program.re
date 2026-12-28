fn fromLoop(): Int { while ((true)) { while true { break; }; return 42; } }
fn fromBranch(): Int { if ((true)) { return 42; } }
fn deadBranch(): Int { while true { if false { break; }; return 42; } }
fn deadTail(): Int { while true { return 42; break; } }
fn shortCircuit(): Int {
    while true {
        "${(false) and (if true { break; true } else { false })}"
        "${(true) or (if true { break; true } else { false })}"
        return 42;
    }
}
fromLoop() + fromBranch() + deadBranch() + deadTail() + shortCircuit()
