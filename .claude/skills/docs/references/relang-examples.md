# Mandatory ReLang example checks

Apply these rules to every new or updated ReLang example, including short programs,
tutorial steps and deliberate errors. Names, signatures and syntax notation may appear
in prose. Describe future behavior in prose until the current implementation supports it.

1. Give each example its own complete `.re` script or `.relang` entry module. It must
   run independently of earlier examples, hidden declarations and shared execution state.
   For an import example, include every dependency as a separate file alongside the entry
   under one source root. Document the entry, arguments and any required host events.
2. Publish the exact tested source. In Writerside, include files from `relang-docs/examples/`
   using the [file conventions](../../../../relang-docs/README.md#check-the-examples).
   For repository READMEs and `SCRIPTING.md`, [regenerate linked displays](../../../../relang-docs/README.md#publish-an-example-in-a-repository-guide)
   with `./gradlew :relang-docs:syncGuideExamples`. For these guides, testing an extracted snippet
   cannot replace the independent source file. Elsewhere link to the tested file or
   generate the display from it.
3. Check each positive example with the current ReLang parser and type checker, then
   execute it in a fresh context. Assert the displayed result against the expectation
   in the file. For suspending programs verify the documented events, resumes and final
   outcome. Check that the explanation agrees with the observed behavior.
4. Allow invalid syntax or semantics only when teaching that specific error. Explain
   the cause and correction. Record the expected diagnostic in the file (`// Error: RL…`
   with the actual code) and assert the first diagnostic matches. An earlier unrelated
   error, unexpected success or different diagnostic fails the example. Test a corrected
   program separately if shown.
5. Register each file with the automated checks. Use `./gradlew :relang-docs:checkExamples`
   for focused checks. Add a focused test for cases outside the harness. Verify the
   rendered source and links when the Writerside build is available. Report skipped
   or failing checks and leave verification open until they pass.

Apply the [Language Guide criteria](../../../../relang-docs/AGENTS.md#language-guide)
even for older plans. Map each changed rule to its section and checked examples.
Report gaps in coverage and navigation separately from passing examples.
