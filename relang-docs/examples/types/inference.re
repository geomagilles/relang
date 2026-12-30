let count = 3;
let optional: Int? = count;
let ready: Bool = optional != none;
if ready { "available" } else { "pending" }
// Result: available
