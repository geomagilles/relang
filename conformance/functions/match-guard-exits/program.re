fn subjectless(): Int {
    match { "${if true { return 1 } else { return 2 }}" == "" -> true, _ -> false }
}

fn subjectPattern(): Int {
    let subject = 1;
    match { subject == (if true { return 3 } else { return 4 }) -> true, _ -> false }
}

fn earlierFalseGuard(): Int {
    match { false -> true, if true { return 5 } else { return 6 } -> true, _ -> false }
}

fn earlierTrueGuard(): Int {
    match { (true) -> 7, _ -> false }
}

fn earlierPossibleArm(flag: Bool): Int {
    match { flag -> 8, if true { return 9 } else { return 10 } -> true, _ -> false }
}

fn nonePatterns(): Int {
    let subjectless = match { true -> 11, _ -> false };
    let present: Int? = 1;
    let subject = match present { none -> 20, _ -> 2 };
    subjectless + subject
}

fn deadBreak(): Int {
    while true {
        match { if true { return 14 } else { return 15 } -> unit, _ -> { break } }
    }
}

fn reachableBreak(): Int {
    var count = 0;
    while true {
        count = count + 1;
        match { if true { break } else { break } -> unit, _ -> unit }
    }
    count
}

fn literalBranch(): Int {
    if true { 16 } else { false }
}

fn eagerRace(flag: Bool): Int {
    timer(0ms) or request("echo", "${if flag { return 17 } else { return 18 }}", 1, 1h)
}

fn eagerJoin(flag: Bool): Int {
    timer(0ms) and request("echo", "${if flag { return 19 } else { return 20 }}", 1, 1h)
}

fn boolAnd(flag: Bool): Int {
    (true) and ("${if flag { return 21 } else { return 22 }}" == "")
}

fn boolOr(flag: Bool): Int {
    (false) or ("${if flag { return 23 } else { return 24 }}" == "")
}

fn typedOperand(): Int {
    -(if true { return 25 } else { 2 })
}

let guards = "${subjectless()}, ${subjectPattern()}, ${earlierFalseGuard()}, ${earlierTrueGuard()}";
let arms = "${earlierPossibleArm(true)}, ${earlierPossibleArm(false)}, ${nonePatterns()}";
let control = "${deadBreak()}, ${reachableBreak()}, ${literalBranch()}";
let operands = "${eagerRace(true)}, ${eagerJoin(false)}, ${boolAnd(true)}, ${boolOr(false)}, ${typedOperand()}";
"$guards, $arms, $control, $operands"
