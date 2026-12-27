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

Minecraft 1.12.2 on either loader. The same jar works on both.

- **Forge** 14.23.5.2847 or newer, with [MixinBooter](https://www.curseforge.com/minecraft/mc-mods/mixin-booter)
  (tested on Forge 2847 and 2860 with MixinBooter 11.18 and 12.5) or FermiumBooter 1.4 or newer (tested with 1.4.1 and 1.7.2),
  Java 8
- **[Cleanroom](https://github.com/CleanroomMC/Cleanroom)** 0.6.8 or newer (tested on 0.6.8, 0.7.18 and 0.7.20), which has
  MixinBooter built in

It works in singleplayer and on servers. Players joining a server don't need it.

### Forge on Java 8: use G1

Launchers such as the CurseForge app start 1.12.2 on Java 8 with only memory settings, so Java uses its old default
garbage collector. That stops the game for about 0.15 s every few seconds while you explore, with or without this
mod. Add these to the profile's Java (JVM) arguments to remove the pauses:

```
-XX:+UnlockExperimentalVMOptions -XX:+UseG1GC -XX:G1NewSizePercent=20 -XX:G1ReservePercent=20 -XX:MaxGCPauseMillis=50 -XX:G1HeapRegionSize=32M
```

On that setup the mod offers them once in chat, with a button that copies them. `client.gcNotice=false` turns that off.
Cleanroom runs on a newer Java that uses G1 already.

## What it does

- Generates and populates new chunks on a worldgen thread instead of the server thread, including ahead of players.
- Reads saved chunks from disk on worker threads, ahead of where players are heading.
- Shapes vanilla overworld, Nether and End terrain on worker threads.
- Encodes chunk saves on worker threads, and writes them to the disk sooner, so a crash or a power cut loses less.
- Fixes a Minecraft 1.12.2 bug where a chunk you come back to while it is being saved returns in its older state, or
  is generated again.
- Speeds up some per-tick entity work (synced data lookups, path finding, items lying still).
- On the client, builds the chunks next to you first, and keeps OptiFine's chunk building in step when you fly fast.

## Benchmark

A tick over 50 ms is a lag spike: the server can't keep 20 TPS.

![Lag spikes while flying: 286 to 15 in vanilla, 303 to 15 with the backport mods, 407 to 31 in Dregora](media/lag-spikes.png)

![Dregora tick times: median 53 to 13 ms, slowest 5% 155 to 37 ms, slowest 1% 2.5 s to 524 ms](media/dregora-ticks.png)

![Pregen speed: vanilla 141 to 149, backport mods 114 to 135, Dregora 47 to 59 chunks per second](media/pregen.png)

On the client, Multi-Core fills in new terrain sooner. It doesn't raise the frame rate.

![Missing terrain while flying: Cleanroom 153 to 128, Forge 106 to 85 columns per frame](media/client-holes.png)

![FPS while flying: Cleanroom 161 to 155, Forge 166 to 166](media/client-fps.png)

![1% low FPS while flying: Cleanroom 52 to 48, Forge 28 to 28](media/client-lows.png)

![Memory while flying: Cleanroom 2.7 to 2.8 GB, Forge 2.0 to 2.2 GB](media/client-memory.png)

<details>
<summary>The numbers as tables</summary>

| Lag spikes (ticks over 50 ms) | Without | With Multi-Core | Change |
|---|---|---|---|
| Vanilla 1.12.2 | 286 | 15 | -95% |
| Backport family mods | 303 | 15 | -95% |
| RLCraft Dregora (234 mod jars) | 407 | 31 | -92% |

| Dregora tick time | Without | With Multi-Core | Change |
|---|---|---|---|
| Median | 53 ms | 13 ms | -75% |
| Slowest 5% | 155 ms | 37 ms | -76% |
| Slowest 1% | 2,542 ms | 524 ms | -79% |

| Pregen speed | Without | With Multi-Core | Change |
|---|---|---|---|
| Vanilla 1.12.2 | 141 chunks/s | 149 chunks/s | +6% |
| Backport family mods | 114 chunks/s | 135 chunks/s | +18% |
| RLCraft Dregora | 47 chunks/s | 59 chunks/s | +26% |

| Client, flying | Without | With Multi-Core | Change |
|---|---|---|---|
| Cleanroom: missing terrain (columns per frame) | 153 | 128 | -16% |
| Forge: missing terrain (columns per frame) | 106 | 85 | -20% |
| Cleanroom: average FPS | 161 | 155 | -4% |
| Forge: average FPS | 166 | 166 | same |
| Cleanroom: 1% low FPS | 52 | 48 | -8% |
| Forge: 1% low FPS | 28 | 28 | same |
| Cleanroom: average heap | 2.7 GB | 2.8 GB | +4% |
| Forge: average heap | 2.0 GB | 2.2 GB | +10% |

</details>

How it was measured, server: a dedicated Cleanroom 0.7.18 server on Java 25 with 8 GB, view distance 16, a fresh
world each time. 1,089 chunks are pregenerated, then one player flies 40 seconds at 33 blocks/s (799 ticks).
Client: singleplayer with the backport mods and OptiFine, on Cleanroom (Java 25) and on Forge 2860 (Java 8),
view distance 16, flying 40 seconds at 33 blocks/s through new terrain. Every number is the mean of three runs,
with and without the mod on the same machine, using the 0.2.0-beta jar with its default settings.

## Settings

Everything is in `config/multicore.properties`, created on first launch. The top of the file explains each
option. If something goes wrong with world generation, set `worldgen.thread=false` first: that turns off the
worldgen thread and keeps the rest.

## Known issues

- With the worldgen thread on, a new world isn't generated exactly as it would be without the mod. Biomes
  match, but some blocks placed while chunks are decorated can differ, because chunks are populated in a
  different order.
- In packs that load Mixin through MixinBootstrap, such as RLCraft 2.9, Multi-Core Chunks works but its tweaks to other mods
  are off. If the backport mods are installed there, the worldgen thread is off too.
- It doesn't raise your FPS. New land shows sooner, and the server side stops lagging.

## Reporting bugs

Open an issue with your `logs/latest.log`, your `config/multicore.properties`, the output of `/multicore status`, your
mod list, and whether you're on Forge or Cleanroom.

## For other mods

`com.exiledradio.multicore.api`: `@ThreadSafe(Job...)`, `MultiCoreAPI.declare(className, job, safety)`, or IMC
(`multicore`, key `declare`, value `"<class>|<JOB>|<SAFETY>"`). Unknown classes stay on the server thread.
`MultiCoreAPI.pool()` is the shared worker pool.

## Building

Java 25 in `JAVA_HOME`, then `./gradlew build --no-configuration-cache`. The build targets Java 8 bytecode so the jar also runs on Forge.
The compat modules compile against jars that aren't in the
repo, copied into `libs-compile/`; `build.gradle` names each one and its version.

## License

LGPL-2.1-only. No Minecraft code or assets are included.
