type Centimes = Int
fn ligne(prix: Centimes, quantite: Int): Centimes = prix * quantite

let prix = 1250;
let quantite = 2;
ligne(prix, quantite)
// Result: 2500
