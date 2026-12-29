# 065 — relang-python SDK

- [ ] Define supported Python versions, platforms, library discovery and packaging. Document how to prepare matching program artifacts. Test wheel installation and version diagnostics outside the checkout.
- [ ] Bind the 064 interfaces. Map values, commands and typed errors. Test buffer lifetimes, cleanup, invalid input and use after close.
- [ ] Wrap native polling and completion for async handlers without blocking the event loop. Preserve attempt identity and distinguish handler failure from interrupted delivery.
- [ ] Reuse the 064 fixtures for fresh-process recovery and parity. Include Python tests in verification, publish runnable examples in the repository and update the integration and coverage documentation. Record full verification and native qualification separately.

Apply the [delivery checklist](../../ROADMAP.md#every-increment) and explain inapplicable checks.
