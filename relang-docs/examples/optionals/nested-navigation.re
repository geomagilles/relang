type Address { city: String? }
type Person { address: Address? }
fn city(person: Person?, backup: String? = none): String =
    person?.address?.city ?? backup ?? "unknown"
let home = city(Person(Address("Lyon")));
let away = city(Person(), "Paris");
let absent = city(none);
"$home/$away/$absent"
// Result: Lyon/Paris/unknown
