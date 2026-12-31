let deadline = timer(1s);
let work = request("echo", 7, 1, 5s);
let winner = wait (work or deadline) catch return;
if winner == deadline {
    work.cancel();
    "elapsed"
} else {
    deadline.cancel();
    "reply"
}
// After resume: elapsed
