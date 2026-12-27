# How ReLang runs on Truffle

Consider the expression `subtotal + shipping()`. If `shipping` suspends, the runtime
must remember the value of `subtotal` and where to put the return value. ReLang makes
these choices before it emits executable instructions.

## From source to instructions

1. The ANTLR parser reads the source. The type checker resolves names and checks
   expressions, retaining locations for diagnostics.
2. `BytecodeLowering` creates a `BytecodePlan` with an evaluation order, local slots
   and suspension sites. The plan identifies which slots a site needs on resume.
3. `BytecodeCompiler` emits operations and resume labels using the Truffle Bytecode
   DSL. `DurableRoot` defines the operations.
4. `BytecodeProgram` manages calls and continuations. A suspension leaves a stack
   of guest frames that can be saved outside the JVM.

On recovery, the runtime can restore the subtotal, finish the call and perform the
addition. Replaying the whole expression could repeat an effect or observe a new value.
See [how recovery works](explanation-resumability.md).

## JVM and native execution

On a matching GraalVM, the JVM distribution can optimize frequently executed guest
functions. The [native interpreter and standalone executables](reference-native-builds.md)
use an ahead-of-time build of the interpreter. Both use the same bytecode operations.
