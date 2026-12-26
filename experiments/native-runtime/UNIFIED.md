# Module loading and event resumption on the shared runtime

At the wait after a 1 MiB HTTP reply, releasing the body reduced the median resume
from **836 µs to 5.58 µs** in C and **1,802 µs to 7.54 µs** in Java.
Both hosts called the same native library. Each call decoded the incoming state
and encoded its replacement.

## Loading the nested loop

Times are **p50 / p95 in µs**. Each process loaded the 2,546-byte loop module
from memory first. The first execution returned a 311-byte StepState and one command.
Repeated loads used the same bytes with a fresh handle, unloaded outside timing.

| Phase | Samples per host | C | Java 25 FFM |
|---|---:|---:|---:|
| Library lookup | 5 | 2,141 / 2,413 | 2,138 / 2,396 |
| Create isolate | 5 | 714 / 865 | 1,441 / 1,720 |
| First module load | 5 | 194 / 222 | 791 / 959 |
| First execution | 5 | 316 / 463 | 845 / 997 |
| Repeated module load | 200 | 34.0 / 40.5 | 46.9 / 73.2 |

Startup samples have no warm-up within the process. The p95 of five is the maximum.
The loader and OS caches may already be warm. Process launch, explicit symbol binding,
ABI/version checks, file reads and teardown are outside these intervals.

## Body lifetime

[Consume](qualification/consume.re) (2,188 module bytes) computes the size and returns
from the function before two waits. [Retain](qualification/retain.re) (2,084 bytes)
reads the body after both waits. Each starts with 246 state bytes. Event 1 receives
the bytes. Event 2 resumes on an integer and suspends again. Event 3 returns the size.
The table measures **event 2**, with 200 samples per cell. State columns show serialized
StepState bytes before and after that event, which are equal here.

| Reply | State released / retained | C released | C retained | Java released | Java retained |
|---|---:|---:|---:|---:|---:|
| Empty | 242 / 260 | 6.42 / 9.33 | 6.83 / 10.4 | 8.54 / 12.3 | 9.04 / 12.6 |
| 1 KiB | 243 / 1,288 | 6.33 / 10.0 | 8.00 / 11.2 | 8.04 / 11.2 | 9.96 / 14.2 |
| 10 KiB | 243 / 10,504 | 6.21 / 10.5 | 13.0 / 20.1 | 7.63 / 14.9 | 31.3 / 47.7 |
| 100 KiB | 244 / 102,669 | 5.00 / 7.58 | 67.4 / 140 | 6.83 / 9.96 | 136 / 243 |
| 1 MiB | 244 / 1,048,845 | 5.58 / 11.7 | 836 / 2,523 | 7.54 / 18.8 | 1,802 / 4,050 |

Receiving the 1 MiB reply still costs 434 / 644 µs in C and 465 / 619 µs in Java
when released immediately. See [all stages](results/unified/summary.csv) for the
receive, carry and finish percentiles at every size.

## Sequential events

The [25 × 20 nested loop](qualification/loop.re) alternated two dispatch sites.
Each of 1,000 waits held exactly one live handle with a fresh ID. State ranged from
311 to 318 bytes while suspended. The final state held zero handles and 81 bytes,
with result 1,000. No completed operations accumulated in the serialized state.

| Events | Samples per host | C | Java |
|---|---:|---:|---:|
| 1–250 | 1,250 | 10.3 / 15.0 | 12.3 / 16.7 |
| 251–500 | 1,250 | 10.5 / 15.1 | 12.3 / 18.1 |
| 501–750 | 1,250 | 10.6 / 14.7 | 12.2 / 17.5 |
| 751–1,000 | 1,250 | 10.5 / 15.3 | 12.0 / 15.9 |

## Reproduce and interpret

Use the [commands, exact revisions and digests](qualification/README.md).
Harness commit `a1976472bfb876e1b1e73b29f8bc1e91a836f13e` measures the patch
library using modules from the old integrated compiler. Both revisions include
#21 (`cfef29b1a34a012d6b9cd647b78fb6bfb09ed4d8`). The legacy negative control
and [historical baseline](BENCHMARK.md) at interpreter revision `161e317` predate #21.
The historical adapters accept raw bodies and snapshots through custom entry points.
The new runs use serialized StepRequest and StepResponse, dispatch commands and
different guest programs. Differences cannot be attributed to #21 alone.

- Apple M4 Pro, 14 CPU cores, 48 GiB, arm64 macOS 26.5.1 (25F80).
  GraalVM Community 25.6.5.1+2.1, JDK 25.0.5.1, Native Image shared library
  with `-Ob --parallelism=6`, Truffle 25.6.5.1, Protobuf 4.37.1.
  Apple Clang 21.0.0 (clang-2100.1.1.101), GNU C17 at -O3. Java host heap capped at 1 GiB.
- [Traces](qualification/Traces.java) feeds each JVM output state into the next input,
  checking IDs, arguments, action order, live handles, state bounds and results.
  Separate preflight processes replay the full transcripts on each host. Each timed
  response must also match byte for byte. Prepared inputs allow the two hosts to
  replay identical events and exclude host-side Protobuf construction and validation.
- [C](qualification/measure.c) times relang_step into a reusable 2 MiB buffer.
  [Java](qualification/Measure.java) times Runner.step including foreign memory
  allocation, copies, any short-buffer retry and the returned byte array.
  The native call includes input copying, Protobuf decoding, restore, execution,
  capture, encoding and output copying. No network, publication or durable store I/O.
- Five fresh processes per host with alternating host order. Each warms up with
  one loop transcript and measures one, then warms up ten cycles per body case
  and measures forty. Sizes increase, released first. The [report](qualification/report.py)
  pools samples by host and stage using nearest ranks. Join [raw nanoseconds](results/unified/timings.csv.gz)
  to [state and module sizes](results/unified/states.csv) by trace and event.
  Setup rows stand alone. The script prints the output directory under build/releases.
