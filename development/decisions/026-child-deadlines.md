# RFC 026 — Child deadlines

Accepted 2027-01-01 for [043](../versions/043-child-deadlines/README.md).

Under pinned §§6.7 and 9.3, a deployment can supply a positive
millisecond timeout per named target. Capture both duration and exact
deadline when committing an intent. Reject unsafe paths until 058.
InvalidPolicy leaves the transition uncommitted. Repair and resume
with the saved event time. Keep a previously committed policy unchanged.

Use ReLang-step/18 to persist the compiler's effect proof and the
existing dispatch deadline fields. Separate child overrides from action
timeouts even for homonymous targets. On a winning scheduler event,
persist FunctionTimedOut and request cancellation together. A delayed
child report cannot overwrite the resolution. A child already created
has its own independent record. A timer race does not cancel the loser.

Keep parent, child, policy and journal in the same backup. Drain or
restore matching artifacts and stores together. Earlier readers could
ignore cancellation or a deadline. Reject mismatched builds. Keep
canonical references separate. Native verification is deferred to 044.
