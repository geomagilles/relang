---
name: feature-plan
description: Plan one ReLang feature by name, roadmap ID or next. Use for impact analysis and acceptance criteria without implementing the change.
---

# Plan one increment

Resolve an ID against the roadmap and `specs/v0.1/Plan/Tickets/`. For `next` use the selection rules in `roadmap`. For a named request trace its specification and current behavior directly. Identify prerequisites and unresolved semantic decisions before proposing implementation.

Deliver a plan in the response or the requested plan file. Leave code and completion status unchanged.

1. State the observable change, non-goals, compatibility risks and exact specification references.
2. Supply minimal valid, invalid and boundary programs with expected values or diagnostic ranges. Include command and event traces when relevant.
3. Trace the nearest existing construct through concrete files and tests. Map each Definition of Done item to a change, a verification-only check or a justified exclusion.
4. Identify suspension points, intermediate values to preserve, snapshot impact and restart cases. Specify how to detect repeated effects.
5. Order the work by dependency, reproducing gaps first and retaining passing coverage. Give actual test commands where available and name missing checks to add. End with full verification.

If the scope cannot leave a usable language increment, propose a smaller coherent split and explain dependencies.
