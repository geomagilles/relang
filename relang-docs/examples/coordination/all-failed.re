let a = request("stock", 1, 1, 5s);
let b = request("stock", 2, 1, 5s);
let race = b or a;
await race;
match race.failure() {
    f: OrFailed -> f.causes[0].meta.sourceId == b.id
        and f.causes[1].meta.sourceId == a.id,
    _ -> false
}
// After 2 resumes: true
