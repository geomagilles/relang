type User { id: Int, name: String? }
type Page { users: [User], active: Bool, raw: Json }
let p = ({ "users": [{ "id": 7, "extra": 0 }, { "id": 42, "name": "Lin" }], "active": true, "raw": [1, 2] }) as Page;
let first = p.users[0].id;
let missing = p.users[0].name == none;
let second = p.users[1].name ?? "";
let raw = p.raw == json("[1,2]");
let active = p.active;
"$first/$missing/$second/$raw/$active"
