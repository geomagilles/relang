let hidden: *Timestamp = timer(1s);
hidden as Awaitable<Timestamp, *Timestamp>
// Error: RL2022
