let icon = "😀"; let alarm: Awaitable<Timestamp, *Timestamp> = timer(1ms); let hidden: *Timestamp = alarm; let same = alarm == hidden; same and hidden != timer(1ms)
