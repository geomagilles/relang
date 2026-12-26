# ReLang resume time by live HTTP body size

A 100 KiB response kept in the checkpoint took **116 µs** per native resume at the median. With 1 MiB it took **1.43 ms**. At the next wait after the function returned, the 1 MiB case had shrunk to **226 bytes** and the next native resume took **3.63 µs**. These measurements include decoding the old state and serializing its replacement.

These are historical results from the pinned test interpreter. See [the reproduction steps](README.md#run-the-checkpoint-benchmarks) and the [per-stage data](results/comparison.csv).

## Same body in both checkpoints

The program receives one simulated HTTP body as raw bytes. It keeps the body across two subsequent waits because it needs the length later. The table measures the middle transition, named `carry` in the data. A small integer event triggers a fresh execution that decodes the previous snapshot, resumes, suspends and writes the next snapshot with the same body. This isolates the cost of large live state from the cost of a new large reply.

| Raw body | Snapshot in and out | Calls per host | Native p50 | Native p95 | Java p50 | Java p95 |
|---|---:|---:|---:|---:|---:|---:|
| Empty | 239 B | 25,000 | 3.58 µs | 5.46 µs | 5.17 µs | 7.42 µs |
| 1 KiB | 1,267 B | 25,000 | 4.83 µs | 6.88 µs | 6.21 µs | 9.25 µs |
| 10 KiB | 10,483 B | 15,000 | 15.71 µs | 21.54 µs | 19.17 µs | 25.75 µs |
| 100 KiB | 102,647 B | 5,000 | 116.10 µs | 145.67 µs | 132.92 µs | 166.92 µs |
| 1 MiB | 1,048,823 B | 1,500 | 1.427 ms | 2.672 ms | 1.569 ms | 2.818 ms |

Snapshot sizes exclude the 37-byte wait envelope. The extra 239–247 bytes contain the two suspended frames, Protobuf length fields, module identity and operation state. A KiB is 1,024 bytes. A MiB is 1,048,576 bytes. The raw body appears exactly once. Native median latency grows roughly in proportion to live bytes beyond the fixed cost of a small checkpoint. The increase from 100 KiB to 1 MiB was 12.3× for 10.24× as much data. The five individual process medians for the 1 MiB case ranged from 1.405 to 1.474 ms in C and 1.510 to 1.606 ms in Java.

## When the cost occurs

These are separate, timed native calls in microseconds. The first four columns follow one advancing execution. The final column measures a separate program that extracts just the length on receipt.

| Body | Receive and save | Read and save again | Read and release | Next small resume | Consume immediately |
|---|---:|---:|---:|---:|---:|
| Empty | 3.25 | 3.58 | 3.67 | 3.13 | 3.25 |
| 1 KiB | 4.25 | 4.83 | 4.13 | 2.92 | 3.50 |
| 10 KiB | 13.50 | 15.71 | 9.25 | 2.92 | 6.96 |
| 100 KiB | 100.21 | 116.10 | 56.67 | 2.92 | 40.63 |
| 1 MiB | 1,191.46 | 1,426.52 | 688.75 | 3.63 | 456.73 |

- **Receive** starts from a 230-byte checkpoint. The new event supplies the body. The next checkpoint contains it.
- **Carry** reads that checkpoint and emits another with the same body.
- **Release** decodes the body one last time, reads its length and returns from the function holding it. Only the integer result crosses the next wait.
- **After** reads and writes a small snapshot. Only the encoded length varies across sizes, giving 224–226 bytes.
- **Consume** runs the second program. It accepts the same bytes and reads their length before the next wait. The body never enters its checkpoint. The incoming bytes still have to cross the native boundary.

If the workflow only needs a small value later, extracting it before suspension avoids repeated copying of the body. This experiment uses a constant-time length lookup. Parsing an HTTP document or extracting fields from JSON has additional costs. The compiler saves all in-scope variables, so the benchmark uses a function boundary to ensure the body leaves scope.

## What determines the latency

A separate instrumented build timed the phases of the carry transition. Each column reports the median duration of that phase in microseconds. The Java runner overhead is excluded from this breakdown.

| Body | Input copy | Protobuf decode | Checks and event | Resume and capture | Protobuf encode | Build reply and copy out |
|---|---:|---:|---:|---:|---:|---:|
| Empty | 0.08 | 0.92 | 0.04 | 1.00 | 1.33 | 0.17 |
| 1 KiB | 0.42 | 1.21 | 0.04 | 0.96 | 1.58 | 0.50 |
| 10 KiB | 3.04 | 3.58 | 0.04 | 1.00 | 4.13 | 3.71 |
| 100 KiB | 30.96 | 25.10 | 0.08 | 1.08 | 25.50 | 36.27 |
| 1 MiB | 344.60 | 349.13 | 0.08 | 1.67 | 340.15 | 389.71 |

At 1 MiB the median per-call share for input copying plus response assembly and copying was 51.69%. Protobuf decoding and encoding accounted for 48.15%. The codec includes defensive byte-array copies in ReLangBytes and conversion to and from Protobuf ByteString. The original boundary copies use byte-by-byte loops. The phase medians come from separate distributions and need not sum to the total median.

## Isolating the native copy loops

The second experiment switches the two native boundary copy loops to bulk ByteBuffer transfers. It retains the same bytecode, Protobuf format, allocation of the response envelope and defensive copies. The runs alternated which variant ran first. Use the original measurements in this table for the comparison.

| Body | Original C median | Bulk C median | C speedup | Original Java median | Bulk Java median |
|---|---:|---:|---:|---:|---:|
| Empty | 3.67 µs | 3.54 µs | 1.04× | 5.25 µs | 5.13 µs |
| 1 KiB | 4.92 µs | 4.38 µs | 1.12× | 6.63 µs | 5.92 µs |
| 10 KiB | 16.21 µs | 11.00 µs | 1.47× | 19.92 µs | 14.63 µs |
| 100 KiB | 120.42 µs | 66.94 µs | 1.80× | 136.19 µs | 82.38 µs |
| 1 MiB | 1.458 ms | 0.923 ms | 1.58× | 1.611 ms | 1.017 ms |

The 1 MiB native median fell by 37%. Its p95 changed much less, from 2.649 to 2.620 ms. Long-tail latency remains a concern. The paired runs established identical checkpoint sizes for every stage. Both variants passed the full byte-content checks.

## Test method and boundaries

- Apple M4 Pro, macOS 26.5.1 arm64, GraalVM Community 25.6.5.1 Native Image quick build, pinned ReLang core 6e3b379, JDK 25.0.1 for the Java runner. A single platform thread drives one isolate per process. Native Serial GC and the Java host each had a 1 GiB maximum heap. This explicit limit differs from the earlier small-state test.
- The prototype adds a byte-response entry point and a length operation. It uses the existing reachability logic and ReLangBytes codec. Only the selected trusted demo modules are supported. The production repository is unchanged.
- The native timer covers the entire C entry point with two reusable 2 MiB response buffers. The Java timer covers the entire Runner.step call, including native allocations and copying inputs and returned bytes. Java allocates at least 64 KiB for output and otherwise sizes it to the larger input plus 1,024 bytes. Neither timer includes module load, payload generation, startup, final result verification, network I/O, queuing or persistence.
- Each host ran five fresh processes. Payload order rotated across runs. Each cycle used a new execution and fed each output into the next call. The same deterministic binary input for each size was prepared before timing. The two programs alternated order. C discarded 1,500 initial 1 KiB cycles and Java discarded 5,000. Each size then received 10% additional warmup. The instrumented version ran three processes at half the samples per size.
- Primary measurements cover 357,500 native and 357,500 Java transitions plus 107,250 diagnostic transitions. The separate copy comparison covers 1,430,000 more transitions. Reported medians pool all timed calls. p95 and p99 use the nearest rank. No outliers or GC interruptions were removed. The machine was active during the benchmark.
- Every execution checks the final body size and operation changes. Both drivers also compare full body bytes during warmup. Independent tests parse saved Protobuf objects, verify the exact bytes appear once, reload the module under a new handle, and check that only the length survives after the function returns. These timings apply to a single opaque byte sequence. Nested objects, many small fields, parsed JSON and compression can have different costs.
