0.8.10: An area can show a cross-section between two heights instead of the surface (/map height), for example a base inside a cave. Never in the Nether, which is always seen from above.

0.8.9: Live update is faster (a placed block is written after a few seconds instead of up to 20) and remembers exactly which blocks changed, so an uploader only has to send those.

- Joining a world no longer prepares the Xaero import. That happens only when you press the import button, and the import then starts by itself.
- A failed upload is shown for a few seconds only; the new error history in the settings keeps it.
- The key you chose for the map comes back in new or updated launcher profiles.
- The website update (live and button) only sends chunks whose blocks or heights changed, not ones where just the shade of grass, leaves or water differs.
- Chunks at the edge of the view no longer replace correct biome colours with guessed ones.
- The Nether on the website is always shown from above its roof, also for areas saved while a lower height was shown.
- Choose which Xaero map is imported; a chat message says when the import is ready.
- Import your Xaero's World Map: everything it has seen appears in this map with real textures, in the game or without it.
- The website coupling hands over block data instead of pictures: many times smaller and faster to upload (see WEBSITE.md).
- Gallery in the game with zoom and full screen.
- Goal area: see what is still black, on the map and as red walls in the world over several kilometres, and how old each part is.
- Coupling with your own website through a folder (areas configurable in game, live update, upload progress in percent).
- Clearer messages with remaining time.
- Fixed: visible chunk squares in water and grass (biome colours are blended), too bright stone, grass and leaves, unreadable grass plants from above.
- Updated to Minecraft 26.4 (needs Fabric Loader 0.20.0 or newer).
