type Book { title: String, copies: Int = 1 }
let book = Book("Dune");
"${book.title}: ${book.copies}"
// Result: Dune: 1
