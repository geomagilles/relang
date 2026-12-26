# Module loading and event resumption on the shared runtime

At the wait after a 1 MiB HTTP reply, releasing the body reduced the median resume
from **851 µs to 5.67 µs** in C and **971 µs to 7.58 µs** in Java.
Both hosts called the same native library. Each call decoded the incoming state
and encoded its replacement.

## Loading the nested loop

Times are **p50 / p95 in µs**. Each process loaded the 2,546-byte loop module
from memory first. The first execution returned a 311-byte StepState and one command.
Repeated loads used the same bytes with a fresh handle, unloaded outside timing.

| Phase | Samples per host | C | Java 25 FFM |
|---|---:|---:|---:|
| Library lookup | 5 | 2,125 / 2,267 | 1,852 / 2,286 |
| Create isolate | 5 | 722 / 753 | 1,385 / 1,400 |
| First module load | 5 | 190 / 196 | 777 / 874 |
| First execution | 5 | 292 / 310 | 871 / 1,023 |
| Repeated module load | 200 | 33.8 / 40.7 | 44.0 / 70.1 |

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
| Empty | 242 / 260 | 6.46 / 9.46 | 7.54 / 9.92 | 7.88 / 11.3 | 8.96 / 11.5 |
| 1 KiB | 243 / 1,288 | 6.42 / 9.08 | 8.67 / 12.1 | 7.92 / 12.8 | 9.88 / 15.4 |
| 10 KiB | 243 / 10,504 | 6.17 / 8.79 | 12.6 / 16.8 | 7.75 / 12.8 | 16.8 / 21.5 |
| 100 KiB | 244 / 102,669 | 5.58 / 8.17 | 67.2 / 112 | 7.17 / 11.7 | 79.2 / 128 |
| 1 MiB | 244 / 1,048,845 | 5.67 / 10.0 | 851 / 2,534 | 7.58 / 18.8 | 971 / 2,781 |

Receiving the 1 MiB reply still costs 438 / 523 µs in C and 473 / 607 µs in Java
when released immediately. See [all stages](results/unified/summary.csv) for the
receive, carry and finish percentiles at every size.

## Sequential events

The [25 × 20 nested loop](qualification/loop.re) alternated two dispatch sites.
Each of 1,000 waits held exactly one live handle with a fresh ID. State ranged from
311 to 318 bytes while suspended. The final state held zero handles and 81 bytes,
with result 1,000. No completed operations accumulated in the serialized state.

| Events | Samples per host | C | Java |
|---|---:|---:|---:|
| 1–250 | 1,250 | 9.96 / 14.9 | 11.8 / 16.7 |
| 251–500 | 1,250 | 10.3 / 14.9 | 11.8 / 17.8 |
| 501–750 | 1,250 | 9.83 / 14.2 | 12.0 / 17.9 |
| 751–1,000 | 1,250 | 10.4 / 14.9 | 12.0 / 16.8 |

## Reproduce and interpret

Use the [commands, exact revisions and digests](qualification/README.md).
Harness commit `ea9a545df868527578f41866a9bdbaadbbe3673a` measures the patch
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
  allocation, copies and the returned byte array. The runner reserves 4 KiB
  beyond the request size with an 8 KiB minimum. The benchmark fails on any
  short-buffer retry. Every reported sample executed the native step once.
  The native call includes input copying, Protobuf decoding, restore, execution,
  capture, encoding and output copying. No network, publication or durable store I/O.
- Five fresh processes per host with alternating host order. Each warms up with
  one loop transcript and measures one, then warms up ten cycles per body case
  and measures forty. Sizes increase, released first. The [report](qualification/report.py)
  pools samples by host and stage using nearest ranks. Join [raw nanoseconds](results/unified/timings.csv.gz)
  to [state and module sizes](results/unified/states.csv) by trace and event.
  Setup rows stand alone. The script prints the output directory under build/releases.
