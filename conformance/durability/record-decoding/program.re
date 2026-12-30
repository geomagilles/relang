type User { id: Int, name: String? }
type Measure { number: Float }
let original = json("{\"id\":1.00000000000000001}");
let big = json("{\"id\":184467440737095516160e-1,\"name\":null}");
let huge = json("{\"number\":1e400}");
let tiny = json("{\"number\":-1e-400}");
await timer(0ms);
let miss = (original as? User) == none;
let hit = big as User;
let overflow = (huge as? Measure)?.number == none;
let negative = 1.0 / (tiny as Measure).number < 0.0;
await timer(0ms);
let value = hit.id;
let absent = hit.name == none;
"$miss/$value/$absent/$overflow/$negative"
