let a = request("stock", 1, 1, 5s);
let flat = a or a or a;
let inner = a or a;
let outer = inner or a;
await flat;
match (flat.failure() & outer.failure()) {
    (x: OrFailed & y: OrFailed) -> x.causes[0].meta.id == x.causes[2].meta.id
        and y.causes[0].meta.sourceId == inner.id
        and y.causes[1].meta.sourceId == a.id,
    _ -> false
}
// After resume: true
