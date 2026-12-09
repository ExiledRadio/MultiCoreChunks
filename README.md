# Multi-Core Chunks

A Cleanroom mod for Minecraft 1.12.2 that moves chunk work off the server thread and onto your other CPU cores.
New land generates on its own thread, saved chunks load ahead of you, and chunk saves are encoded on worker
threads, so the server keeps ticking while you explore.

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

One player flying at 33 blocks/s for 40 seconds with view distance 16, on a dedicated Cleanroom 0.7.18 server.
Each number is the average of three runs. The backport and Dregora runs also had
`population.skipUngeneratedNotify=true`, which is off by default.

| Setup | Ticks over 50 ms, without | With Multi-Core | Pregen, without | With Multi-Core |
|---|---|---|---|---|
| Vanilla | 289 of 799 | 13 | 140 chunks/s | 144 chunks/s |
| Backport family mods | 297 of 799 | 16 | 121 chunks/s | 141 chunks/s |
| RLCraft Dregora | 390 of 799 | 63 | 49 chunks/s | 63 chunks/s |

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
