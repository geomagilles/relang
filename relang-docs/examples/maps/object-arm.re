let response = match { true -> { "price": 1.0 / 10.0, "count": 18446744073709551616 }, _ -> ({}) };
response
// Result: {"price":0.1,"count":18446744073709551616}
