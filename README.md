# Multi-Core Chunks

Minecraft 1.12.2 does almost all chunk work on one thread. When you explore, that thread generates new land,
loads saved chunks and writes them back to disk, and the server lags behind. Multi-Core Chunks spreads that work
over the rest of your CPU. New land generates on its own thread, saved chunks load before you reach them, and
saves are encoded in the background. In our tests, lag spikes while flying dropped by 84 to 96 percent.

[![Flying without and with Multi-Core](media/flight-compare.jpg)](https://github.com/ExiledRadio/MultiCoreChunks/releases/download/0.1.0-beta/multicore-flight-side-by-side-small.mp4)

Same flight, same moment. Left: without Multi-Core, the world ends a few chunks ahead. Right: with it, terrain
reaches the horizon. Click the picture for the 15 second video.

**This is a beta for early access testers.** Back up your worlds before trying it.

## Requirements

- Minecraft 1.12.2 on [Cleanroom](https://github.com/CleanroomMC/Cleanroom) 0.7.16 or newer (tested on 0.7.18)
- Java 25

It works in singleplayer and on servers. Players joining a server don't need it.

## What it does

- Generates and populates new chunks on a worldgen thread instead of the server thread, including ahead of players.
- Reads saved chunks from disk on worker threads, ahead of where players are heading.
- Shapes vanilla overworld, Nether and End terrain on worker threads.
- Encodes chunk saves on worker threads.
- Speeds up some per-tick entity work (synced data lookups, path finding, items lying still).
- On the client, builds the chunks next to you first, and keeps OptiFine's chunk building in step when you fly fast.

## Benchmark

A tick over 50 ms is a lag spike: the server can't keep 20 TPS. Here is how many of them a fast flight causes.

| Modpack | Lag spikes without | With Multi-Core | Fewer |
|---|---|---|---|
| Vanilla 1.12.2 | 289 | 13 | 96% |
| Backport family mods | 297 | 16 | 95% |
| RLCraft Dregora (234 mod jars) | 390 | 63 | 84% |

In Dregora, the heaviest pack tested:

- The median tick drops from 41 ms to 15 ms.
- The worst 1% of ticks drop from 2.4 seconds to 0.5 seconds.
- Pregenerating a world is 29% faster: 63 chunks/s instead of 49.

| Pregen speed | Without | With Multi-Core | Change |
|---|---|---|---|
| Vanilla 1.12.2 | 140 chunks/s | 144 chunks/s | +3% |
| Backport family mods | 121 chunks/s | 141 chunks/s | +17% |
| RLCraft Dregora | 49 chunks/s | 63 chunks/s | +29% |

How it was measured: a dedicated Cleanroom 0.7.18 server on Java 25 with 8 GB, view distance 16, a fresh world
each time. 1,089 chunks are pregenerated, then one player flies 40 seconds at 33 blocks/s (799 ticks). Every
number is the mean of three runs, with and without the mod on the same machine. The backport and Dregora runs
also had `population.skipUngeneratedNotify=true`, which is off by default.

## Settings

Everything is in `config/multicore.properties`, created on first launch. The top of the file explains each
option. If something goes wrong with world generation, set `worldgen.thread=false` first: that turns off the
worldgen thread and keeps the rest.

## Known issues

- With the worldgen thread on, a new world isn't generated exactly as it would be without the mod. Biomes
  match, but some blocks placed while chunks are decorated can differ, because chunks are populated in a
  different order.

## Reporting bugs

Open an issue with your `logs/latest.log`, your `config/multicore.properties`, and your mod list.

## For other mods

`com.exiledradio.multicore.api`: `@ThreadSafe(Job...)`, `MultiCoreAPI.declare(className, job, safety)`, or IMC
(`multicore`, key `declare`, value `"<class>|<JOB>|<SAFETY>"`). Unknown classes stay on the server thread.
`MultiCoreAPI.pool()` is the shared worker pool.

## Building

Java 25 in `JAVA_HOME`, then `./gradlew build`. The compat modules compile against two jars that aren't in the
repo: Update Aquatic Backport 1.3.1 and Open Terrain Generator 1.12.2 v9.7, copied into `libs-compile/`.

## License

LGPL-2.1-only. No Minecraft code or assets are included.
