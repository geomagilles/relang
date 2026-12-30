type Person { name: String? }
fn lookup(): Person? {
    await timer(0ms);
    return Person()
}
fn fallback(): String {
    await timer(0ms);
    return "Ada"
}
fn greet(person: Person?): String {
    if person != none {
        await timer(0ms);
        return person.name ?? "missing"
    }
    return "absent"
}
let known: Person? = Person("Lin");
let first = known?.name ?? fallback();
let second = lookup()?.name ?? fallback();
let third = greet(known);
"$first/$second/$third"
