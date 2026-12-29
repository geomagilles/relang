type Whole = Int; let reading: Float? = 42.0; let measured = reading as? Whole; let precise = 1e30 as Whole; let optional = 1.5 as? Int; let fixed = 42 as Int; (measured & precise & optional & fixed)
