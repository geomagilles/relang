# Child executions

Use `spawn` to run a function in a separate execution. Keep the handle if
you want to do more work before reading the result. Here the child doubles
the value of `count` at the call site. Changing the parent variable afterward
leaves the child's argument at 21.

<code-block lang="text" src="../examples/spawn/capture.re"/>

`spawn double(count)` produces an `Awaitable<Int, *Int>`.
The child has its own stack and checkpoint. The parent can suspend at
`await work` until the host reports the child's outcome. The result is
`42` on success or a [failure](reference-failures.md) if the child fails.
Use `await spawn f(x)` to read the result immediately when it becomes available.

## Which arguments reach the child?

Name a declared function, including an imported one. You cannot spawn a
lambda, a variable holding a function, a constructor or a built-in.
The usual [argument rules](reference-functions.md#named-arguments-and-defaults)
apply. An `Int` argument needs an explicit conversion for a `Float` parameter.
The checker groups positional arguments of the same declared type,
even when another type separates them. If a group has several members,
use bare names matching their parameters or
[named arguments](reference-functions.md#matching-positional-names)
to avoid a warning. Distinct nominal types form separate groups.

The parent evaluates explicit arguments in source order, then omitted
defaults in parameter order. In this example the first default reads the
parent's ID. The second waits for a timer. Only after the timer fires
can the host start the child.

<code-block lang="text" src="../examples/spawn/defaults.re"/>

The child reads its own `self.id` and the parent's ID in `self.parentId`,
a `String?`. It returns `job-1`, the ID of the parent in this example.
If the parent restarts during the wait, it keeps the arguments it already
evaluated.

An omitted default cannot return early from the function at a spawn site.
The compiler rejects this call even though the supplied value is a success.

<code-block lang="text" src="../examples/spawn/default-exit.re"/>

Supply the argument explicitly to skip that default.

<code-block lang="text" src="../examples/spawn/explicit.re"/>

The compiler must know the result type. Add a return type annotation if
inference cannot determine it. Arguments and results must be transferable
between executions. A handle
belongs to the execution that created it. The compiler checks the entire
type, including alternatives you don't select and elements of empty lists.
For example, this function tries to return a timer handle.

<code-block lang="text" src="../examples/spawn/invalid.re"/>

Await the timer in the child and return its outcome instead.

## Reading failures and canceling work

A direct function call preserves a returned failure. If a child returns
a failure at the top level, even through `catch return`, the parent receives
`FunctionFailed`. Its `functionName` and `childExecutionId` identify the
child call. Read `cause` for the original failure. A failure inside a list
remains data.

<code-block lang="text" src="../examples/spawn/failed.re"/>

Here the child canceled its own timer. If the host cancels the child itself,
the parent receives `FunctionCanceled` with `canceledAt`. A child panic
produces `FunctionPanicked` with `panicId`.

Calling `cancel()` on the child handle requests cancellation. The handle
stays pending until the host reports an outcome. Losing a race or finishing
the parent successfully leaves the child running. A parent that fails,
panics or is canceled requests cancellation of its outstanding children.

See how the [JVM worker](reference-recovery.md#managing-a-child),
[step host](reference-step.md#starting-a-child) or
[Python host](reference-python.md#running-a-compiled-child) starts a child
and reports its outcome after a restart.
