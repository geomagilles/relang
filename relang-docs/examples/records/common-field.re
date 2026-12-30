type Ticket = Open | Closed
type Open { id: Int }
type Closed { id: Int, reason: String }
let ticket: Ticket = Closed(3, "paid");
let label = match ticket {
    is Closed -> ticket.reason,
    is Open -> "open"
};
"${ticket.id}: $label"
// Result: 3: paid
