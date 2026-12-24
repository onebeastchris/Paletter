# Benchmarks and memory

Reference numbers for the hot paths and for what a palette retains. Only `MemoryBaselineTest` is part of
`./gradlew build`. Timings come from quick runs on a shared laptop: compare runs on the same machine only.

## Speed (JMH)

`paletter/src/jmh`: `HotPathBenchmark` (per-packet lookups), `ExtendBenchmark` (extending by a session layer),
`ContentionBenchmark` (eight threads on one palette: a number far above the single threaded one means a shared lock or
cache line), `StartupBenchmark` (one cold shot per fork: `build()` of every bundled release, then a lookup of each).

```
./gradlew :paletter:jmh                                  # full run, slow and memory-heavy
./gradlew :paletter:jmh -Pjmh.includes=HotPath -Pjmh.warmups=1 -Pjmh.iterations=2 -Pjmh.forks=1   # quick
./gradlew :paletter:jmh -Pjmh.includes=HotPath -Pjmh.profilers=gc   # bytes allocated per operation
./gradlew :paletter:jmh -Pjmh.includes=Startup -Pjmh.warmups=0 -Pjmh.iterations=1 -Pjmh.forks=5
```

Results go to `paletter/build/results/jmh`. Lookups allocate nothing except the `ItemData` that `encode` returns
(`HotPathTest` counts it).

| Benchmark | Now |
|---|---|
| `ExtendBenchmark.extend` (a layer of one block) | 121 us |
| `ExtendBenchmark.extendStacked` (over 20 custom blocks) | 173 us |
| `HotPathBenchmark.resolveState` / `resolve` (an item) | 13 ns / 23 ns |
| `HotPathBenchmark.blockBehaviour` / `resolveItemBehaviour` | 56 ns / 83 ns |
| `HotPathBenchmark.decodeRuntimeId` | 46 ns |
| `HotPathBenchmark.blockStateExact` (a state's `NbtMap` to its handle) | 371 ns |
| `ContentionBenchmark.extend` / `resolveStateBehaviour` (eight threads) | 195 us / 20 ns |
| `ContentionBenchmark.rarity` (eight threads) | not measured yet |
| `StartupBenchmark.vanilla` (every release, with behaviour) | about 3 to 5 s |
| `StartupBenchmark.withoutBehaviour` | about 2.2 to 3 s |

Behaviour values cost about 1 to 2 s of `build()` (before the columns were built in one pass, not measured since);
`behaviour(false)` skips them. A Paletter builds the generated behaviour data up to its newest served version only.

## Memory (JOL)

`MemoryBaselineTest` measures the retained size of one compiled vanilla palette (newest and oldest version) and what
one `extend` adds, each in a forked JVM with pinned flags (serial collector). It prints `MEMORY` lines and fails
above its limits (constants in the test, about 10% over the measured value). Raise one only for a reason, and say so in
the commit.

```
./gradlew :paletter:test --tests '*MemoryBaselineTest' -i
```

| What | Bytes (behaviour off) |
|---|---|
| vanilla palette, newest / oldest version | 11.9 MB / 13.3 MB |
| every served version but the oldest | 18.3 MB |
| `extend` by a layer of two blocks / with an item and a block in creative | 53 KB / 300 KB |
| bundled behaviour values of every version, shared | 2.0 MB heap, 1.7 MB metaspace |
| behaviour columns of the newest palette (dictionary coded, a byte per state and key) | not measured yet; 2.2 MB before |

What keeps these small:

- Block states are generated definitions (`internal.vanilla.blocks`), not data: the version files are about 45 KB each.
- State indexes are open addressing tables over `BlockStates#hash`, never `HashMap`s keyed by `NbtMap` (iterating an
  `NbtMap` keeps an entry set view of about 48 bytes on every state).
- What only compiling uses is released once every served palette is compiled; a lookup that needs it builds it again.
- An extension that places nothing in creative shares the creative content with its parent.
- Gzip reads are buffered on the inflated side.
