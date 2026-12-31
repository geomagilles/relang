fn collect(alarm: *Timestamp?): [!Timestamp] {
    if alarm == none { return [] };
    await [alarm]
}
collect(none)
// Result: []
