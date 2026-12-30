type Person { name: String }
type Directory { users: Map<Int, Person>? }
let dir = Directory(users: { -1: Person("Ada") });
let user = dir.users?[-1]?.name ?? "missing";
let m: Map<Int, Int?> = { 1: 2, 18446744073709551616: none };
let newer = m.put(1, 3);
let before = m[1] ?? 0;
let after = newer[1] ?? 0;
let absent = newer[42] ?? 4;
let stored = newer[18446744073709551616] ?? 5;
let labels: Map<String, String> = { "\$x": "ok" };
let label = labels["\$x"] ?? "missing";
"$user/$before/$after/$absent/$stored/$label"
