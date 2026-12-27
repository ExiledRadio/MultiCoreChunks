# Changelog

## 0.3.2-beta

- Fixed chunks no longer being saved until the server was restarted, and the server hanging when stopped, in packs with the
  MC-119971 patch of FermiumMixins or RLMixins turned on, such as RLCraft 2.9.3. 0.3.0-beta and 0.3.1-beta have
  this bug. Those packs keep their own chunk saving now, and `chunkSaving.fastWrites` stays out of it.
- Fixed server crashes (`ConcurrentModificationException`) with FermiumBooter and the backport mods. The fixes that make those
  mods safe with the worldgen thread were only loaded with MixinBooter or Cleanroom. FermiumBooter 1.4 and newer load them now.
- Fixed another crash of the same kind in Nether Update Backport, which could happen with every Mixin loader.
- Multi-Core's tweaks to other mods, such as Quark and Open Terrain Generator, also load with FermiumBooter.
- With a Mixin loader that can't load those fixes, such as MixinBootstrap, the worldgen thread turns itself off when backport
  mods are installed. The log says so.

## 0.3.1-beta

- Fixed missing chunks in new land: holes of 2 x 2 chunks that stayed until you left and came back.
- Fixed chunks that stayed missing after several players flew at once. They now fill in once the players stop.
- Autosaves no longer freeze a busy server for several seconds. With 4 players flying, the longest pause went from 8 to 12
  seconds down to 1 to 2.
- Fixed server hangs when the server and a mod's world generator waited for each other, also while saving or when you left
  the world, for example with Biomes O' Plenty.
- Fixed a server crash, and missing blocks below y 0, when Caves & Cliffs Backport upgrades an old world (y 0 to 255) with
  Multi-Core Chunks installed ("The value 50 is not in the specified inclusive range of 0 to 15"; the first number varies).
  Chunks that were damaged before are not repaired.
- Fixed a server crash while chunks are sent to players ("exceeds maxCapacity").
- Fixed chunks going back to an older state, or generating again over what was there, when you came back to them while
  they were being saved. Minecraft 1.12.2 has this bug by itself.
- Fixed a crash on launch in packs such as RLCraft Dregora ("NBTTagListMixin was loaded too early").
- Fixed kicks and missing animals with Tricky Trials Backport 1.4.0.
- Less memory used after a restart in worlds with many structures.

## 0.3.0-beta

- Fixed a memory leak on servers and in single player: chunks a player had left could stay loaded until the
  server stopped, because the worldgen thread's hand-over of finished chunks took them back off the unload queue. In a
  test with 4 players flying for 10 minutes, loaded chunks in the Overworld went from 9,700 to 900 (the plain game
  keeps about 850), and memory used from 2.8 GB to 1.6 GB; before, a 4 GB server ran out of memory in 20 minutes.
- Chunks loaded outside every player's view (1.12's light check at the edge of the view, some mods) are now unloaded
  after up to 30 seconds, as later versions do, unless Forge keeps them loaded (`fixes.unloadUnwatchedChunks`).
- Much less damage to new land when the game or server is killed without saving (a crash, a power cut, a killed
  process). Minecraft 1.12.2 writes saved chunks one at a time, in random order, pausing 10 ms after each, and loses
  every chunk still waiting. Multi-Core now writes them oldest first without the pause (`chunkSaving.fastWrites`).
  In 25 hard kills while flying, decorations lost, placed twice or missing with their chunk: 0.2.0-beta 18.5%,
  plain Minecraft 8.3%, 0.3.0-beta 1.2%. Every restart loaded, with no unreadable chunk.
- `save-all` sent over the remote console (backup scripts) no longer fails to save chunks or hangs the server. 1.12
  runs those commands off the server thread, with or without this mod; they now run on it (`fixes.rconOnServerThread`).
- A mod's world generator that crashes or gets stuck on the worldgen thread now moves to the server thread instead of
  taking the server down. It is named once in the log and remembered in `config/multicore-server-thread.txt`
  (`worldgen.moveFailing`, `worldgen.stuckSeconds`).
- Crash reports have a Multi-Core section: version, loader, settings you changed, what the worldgen thread was doing.
- `/multicore status` prints the same, for bug reports.
- Autosaves, `save-all` and stopping the server now save chunks that were being decorated at that moment, instead
  of skipping them.
- Fixed a server crash in the Nether with Nether Update Backport 1.4.2 (its light repair, queued from the worldgen
  thread; "ConcurrentModificationException" in NetherLightRepair).
- Work that seven other backport mods keep for the server thread (Caves & Cliffs deepslate and world upgrade,
  Village & Pillage workstations, Trails & Tales note block heads, Buzzy Bees FutureMC migration, Backport Core
  /locate, Wild Update 1.4.1 deep dark decoration) is no longer done from the worldgen thread, where it could crash
  the server or lose entries.
- Runs on Cleanroom 0.6.8 and newer (tested on 0.6.8, 0.7.18 and 0.7.20).

## 0.2.0-beta

- Runs on Forge 14.23.5 too, with MixinBooter (tested with MixinBooter 11.18 and 12.5). The same jar still runs on Cleanroom.
- Built for Java 8, so it works on Forge's Java 8.
- Keeps OptiFine's per-frame chunk update limit again. Lifting it cost 10 to 18 percent of your FPS while flying.
  `client.optifineChunkUpdateScale` replaces `client.optifineChunkUpdates`.
- New chunks are sent no faster than your client can take them, as in Minecraft 1.20.2 (`chunks.sendPacing`).
- Changed chunks right around you are built on the builder threads (`client.threadedNearBuilds`).
- Faster flying with OptiFine: waiting chunk builds are no longer reshuffled every frame.
- On Java 8 with its default garbage collector (the CurseForge app on Forge), the game pauses for about 0.15 s every
  few seconds, with or without this mod. Multi-Core now says so once in chat, with a button that copies the G1 Java
  arguments and one that hides the message. `client.gcNotice=false` turns it off.
- Loads in packs that use MixinBootstrap instead of MixinBooter, such as RLCraft 2.9. Its tweaks to other mods are off there for now.
- The client render backlog log line now needs `debug.stats=true`.
- Fixed two crashes in Dregora from the worldgen thread: one while another mod read a chunk's tile entities, and an
  "Index -1 out of bounds" while blocks were being placed.
- Fixed blocks no longer updating their neighbors after some structures generated (Wild Update's and Tricky Trials'):
  breaking kelp left the kelp above it floating.
- Fixed Ice and Fire dragons sleeping inside solid stone with Caves & Cliffs' modded ore heights.
- Fixed a server crash while pregenerating with Update Aquatic Backport (kelp and seagrass placed on population threads).
- Fixed a server crash with Backport Core 1.8.1 and older (features it places later, queued from the worldgen thread).
- Fixed a rare server crash sending a chunk the worldgen thread was still writing ("exceeds maxCapacity" in SPacketChunkData).

## 0.1.0-beta

First beta, for early access testers.

- New chunks generate and populate on a worldgen thread, also ahead of players.
- Saved chunks are read on worker threads ahead of players; chunk saves are encoded on worker threads.
- Vanilla overworld, Nether and End terrain is shaped on worker threads.
- Faster entity data lookups, path finding and resting items.
- Client: chunks next to you build first; OptiFine keeps up when flying fast.
