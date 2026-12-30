type Person { name: String }
let xs = [10, 20];
let ys = xs.append(30);
let last = xs[-1];
let middle = ys[1..][-2];
let first = xs?[..1]?[0] ?? 0;
let end = ys?[0..=-1]?[-1] ?? 0;
let name = [Person("Ada")]?[0]?.name ?? "missing";
let huge = xs?[18446744073709551616] ?? 7;
let missing = xs?[-18446744073709551616..1]?[0] ?? 9;
"$last/$middle/$first/$end/$name/$huge/$missing"
