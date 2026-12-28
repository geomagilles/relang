type Box { primary: Int, secondary: Int }
type Exit { value: Unit }

fn unconditional(flag: Bool): Int {
    Exit { value: if flag { return 11 } else { return 12 } }
}

fn conditional(flag: Bool): Int {
    let box = Box {
        primary: if flag { return 20 } else { 21 },
        secondary: 2
    };
    box.primary + box.secondary
}

fn skipLaterBreak(): Int {
    while true {
        Box {
            secondary: if true { return 31 } else { return 32 },
            primary: if true { break } else { break }
        };
    }
}

fn loopControl(): Int {
    let i = 0;
    while true {
        i = i + 1;
        Box {
            primary: if i < 2 { continue } else { break },
            secondary: 1 / 0
        };
    }
    i
}

fn nestedLoop(): Int {
    while true {
        while true {
            Box { primary: if true { break } else { break }, secondary: 0 };
        }
        return 41;
    }
}

fn nestedHeader(): Int {
    let count = 0;
    while true {
        count = count + 1;
        while Box { primary: if true { break } else { break }, secondary: 0 }.primary > 0 { }
    }
    count
}

"${unconditional(true)}, ${unconditional(false)}, ${conditional(true)}, ${conditional(false)}, ${skipLaterBreak()}, ${loopControl()}, ${nestedLoop()}, ${nestedHeader()}"
