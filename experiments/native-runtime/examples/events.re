fn fetch(path: String) {
    return dispatch("http.get", path);
}
let a = fetch("/items");
let b = fetch("/prices");
let items = await a;
let prices = await b;
await dispatch("store", (items & prices));
