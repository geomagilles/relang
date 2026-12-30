type Ticket = Int | String
fn describe(ticket: Ticket): String {
    match ticket {
        n: Int -> "number $n",
        s: String -> s
    }
}
(describe(7) & describe("guest"))
// Result: (number 7 & guest)
