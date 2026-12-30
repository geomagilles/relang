type User { id: Int, name: String? }
let user = ({ "id": 7, "extra": 0 }) as User;
let name = user.name ?? "guest";
let id = user.id;
"$id/$name"
// Result: 7/guest
