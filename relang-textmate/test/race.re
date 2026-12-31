let icon = "😀"; let a = timer(1ms); let b = timer(2ms); let race = a or b; let hidden: *Timestamp = race; let winner = wait race catch return; let fired = await hidden catch return; fired
