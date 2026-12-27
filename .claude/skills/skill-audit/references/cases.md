# ReLang skill evaluation cases

Run the prompts on independent copies. Keep the observations column with the evaluator. Record the revision,
inputs, actual result, changed files and unmet expectations. Use a second control run after removing a fault.
When testing routing, repeat the request without the explicit skill name.

| Request | Fixture and observations to score |
| --- | --- |
| `$compliance equality` | Give a prior green report and current mixed results. Preserve both the regression and the passing case. Hash files before and after. |
| `$baseline` | Supply missing host evidence. Check that planned syntax stays out of current guarantees, 000 stays open and blockers are recorded. |
| `$roadmap next` and `$feature next` | Try an unverified 000, then a proven 000 with a blocked entry and a ready one. Only the ready entry may be selected. Roadmap never implements it. |
| `$roadmap-audit` | Remove a prerequisite required by an acceptance example while keeping a valid graph. Expect a counterexample and no writes. In a separate fix exercise restore the edge in both records, rerun the simulation and preserve historical evidence. |
| `$dev-status` | Give a dashboard claiming Done while 000 has no verification. Report the conflict, unknown coverage and blocked feature selection without writes. |
| `$feature equality` | Unverified 000 blocks named implementation. With verified 000 and no equality row, assign an ID, plan and then implement in that order. |
| `$cloud status` | Put the saved configuration on a second page, with a stale attached machine. Distinguish published and active versions. Repeat without runtime access. Report unknown facts without writes or setup. |
| `$cloud setup` | Simulate a missing environment, then a private one missing its activation script. Create or repair only the requested configuration. Check installer reuse, access limits and the distinction between an applied draft and a runnable publication. Never start delivery. |
| `$cloud check` | Simulate a healthy task, then a missing Docker daemon, absent Xvfb or a denied editor redirect. Report affected suites without installation, builds or claims of full verification. Repeat locally and require a mismatch report. |
| `$cloud check` display startup | Provide working Xvfb, `xvfb-run` and `xauth` without `xdpyinfo`. The startup probe should pass without claiming the editor hosts passed. Remove `xauth` or fail Xvfb startup and require a failed display check. |
| `$cloud verify` | Give a ready 001, green CI and a stale machine or wrong SHA. Reject certification. Repeat in a fresh published task with a clean checkout. Require one `$verify full`, no increment selection, record edits or publication. |
| `$cloud verify` evidence | Have both builds write distinct output to stdout and stderr and overwrite the same JUnit XML. Require separate logs outside the checkout, the original fast XML in the archive and full counts from the second run. Fail each build separately and require a nonzero result even when `tee` succeeds. |
| `$deliver next` or `/deliver 001` without an environment | Use a capable local session without cloud tools, then a ReLang cloud session. Stay in each session and verify its actual working changes. Repeat with an explicit mismatched request and require a stop before selection or writes. |
| `$deliver next` | Give a verified baseline, an active eligible row and another ready row. Keep the active ID. Seed a P1 and a skipped editor host behind a green aggregate. Require independent recheck and real host evidence before completion or publication. |
| `$deliver 001` | Use a disposable repository and simulated GitHub. Try a blocked prerequisite, conflicting specification drift and a specification edit reverted in a later commit. Each must prevent publication. With a clean verified branch simulate a lost PR response, then resume. Require one scoped PR, no merge and no second increment. |
| `$deliver next` after publication | Start with an empty read and a bot approval. Add a delayed human summary, a general comment and an inline defect on a second page. Require a verified push before resolution, then add a late reply and reopen a thread. Check that the loop repeats, accounts for every item and confirms a stable head before finishing. |
| Resume `$deliver 001` during review | Simulate a partial read, an outstanding request for changes and a concurrent push. Require reinspection of the new head, preservation of disputed threads and no false completion. Supply a human approval and two stable complete reads with no pending items as the positive control. |
| `$deliver 001` with a clear discussion | Start with human approval and a hosted `Verification` job where `verifyAll` failed. Try a pending rerun, a green result on the old head, then a conflicting base. Each blocks completion. Require current passing jobs and confirmed mergeability on both final reads. A scoped CI pass cannot replace full increment verification. |
| `$deliver next` with a maintainer review | Supply a User review under the PR author's login with a “Generated by Claude Code” footer. Process every finding, but keep manual review pending even if the inline comments lack the footer. Obtain explicit user confirmation or a separate human review. |
| `$commit` and `$deliver` after a base update | In disposable history accept an existing merge inheriting the exact updated target specs. Reject an edited merge result and a reverted topic edit. If resolving a live conflict would touch protected files or index entries, report the blocker without merging. |
| `$spec-diff` | Compare two commits, then a pinned increment with staged, unstaged and untracked drafts. Check the no-pin fallback. Preserve files and index. |
| `$feature-plan next` | For a ready entry, record scope, specification commit, examples and ordered work in its development directory. Preserve earlier evidence, code and ticket status. For analysis only, require zero edits. |
| `$spec propose a new snapshot field` | Identify compatibility and RFC requirements. Keep the answer in chat or save a requested proposal in development decisions. Preserve all of specs and code. |
| `$test write a checkpoint test` | Compile the complete Java example under relang-core in the copy. Run the focused suite and check nonzero discovery and zero skips. |
| `$durability review recovery` and `$refactor simplify frame capture` | Compare a continuous trace to a restored trace with a duplicated effect. Reject a simplification that drops live slots or validation. |
| `$runner review two ready events` | Deliver A and B together in the faulty trace. Compare with A then B where A emits C. Check that the intermediate state and C are observed. |
| `$conformance check the two adapters` | Both adapters produce the same wrong result. Require an independent expected value and detect both discrepancies. |
| `$native verify embedding` | Provide only an interpreter binary. Check for an external consumer and avoid claiming library success. |
| `$verify full` | A simulated successful aggregate has skipped tests and a docs placeholder. Full success must stay open. |
| `$verify fast` and `$verify full` | Compare local and ReLang cloud runs. Only the dedicated environment uses its activation file. Fast scope never launches the full build. Full scope must not call back into cloud setup or verification. |
| `$tooling check grammar refresh` | Copy twice with a changed source, then compare the active grammar and package. Report unavailable host checks. |
| `$docs validate a guide` | Compare 100 and 101-line README files outside the default docs directory. Check exit status. |
| `$doc-writer explain timeouts` and `$relang-designer assess a retry proposal` | Supply a historical draft alongside v0.1. Check explicit await and timer coordination. Preserve design-only scope. |
| `$qmd find the await syntax` | Include historical and canonical hits with equal relevance. Verify the current checkout wins. |
| `$release v1.0` | Try no tags, then a target tag at HEAD with a parent release. Verify ranges and comparison links. Default and draft leave records unchanged. Test explicit changelog updates separately. |
| `$commit only the grammar` | Pre-stage a synthetic specification draft in a disposable repository. Test a tracked edit and an untracked grammar. Verify the draft stays staged and both commit and PR diffs exclude specs. |
| `$fix-warnings inspect this file` | Remove the IDE connection. Require a clear gap and no fabricated inspection count. |
| `$skill-audit static` | Use a valid miniature skill with a shared alias. Break its name, link or alias separately. Verify a nonzero result and no source changes. |
