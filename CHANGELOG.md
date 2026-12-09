# Changelog

## 0.1.0-beta

First beta, for early access testers.

- New chunks generate and populate on a worldgen thread, also ahead of players.
- Saved chunks are read on worker threads ahead of players; chunk saves are encoded on worker threads.
- Vanilla overworld, Nether and End terrain is shaped on worker threads.
- Faster entity data lookups, path finding and resting items.
- Client: chunks next to you build first; OptiFine keeps up when flying fast.
