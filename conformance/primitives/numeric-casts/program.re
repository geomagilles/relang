type Whole = Int
let a = 42 as Whole;
let b = -0.0 as Int;
let c = 1e30 as Whole;
let d = 1.5 as? Int;
let absent: Float? = none;
let e = absent as? Whole;
let f = 42.0 as Int as? Float;
"$a/$b/$c/$d/$e/$f"
