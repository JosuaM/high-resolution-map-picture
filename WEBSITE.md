# Coupling High Resolution Map Picture with your own website

The mod has **no network code**. It writes map data into a folder; a program of yours (the *uploader*) puts them on your website and tells the mod how it went. That way nothing about any particular website is built into the mod, and you decide what gets published.

You do not need any of this if you only want images: leave "Website" switched off and use "Render image".

## 1. In the game

1. Press **K**, then "Areas & website".
2. Switch **Website** on.
3. Add at least one area (name and `x1 z1 x2 z2`, or select it on the map and save it as a preset) and tick **Web**. Only chunks inside these areas are written. Areas belong to the world or server they were created in and to the layer (Overworld, Nether, …).
4. Optional: your own **tile folder** (default `<Minecraft>/high-resolution-map-picture/web/`) and the **address** of your map page (for the "Browser" button).
5. Press **Update website** (or `/map web`), or switch on **Live update** (`/map live`) to write new and changed chunks automatically while you play.

## 2. What appears in the folder

The mod hands over **block data, not pictures**: your website draws the map itself with the block textures. This is many times smaller than image tiles.

```
web/
  outbox/
    2026-12-13_16.24.19.614/        one update (local time, sorts by age)
      overworld/blocks.bin          the changed chunks of this layer
      nether/blocks.bin             other layers: nether (always the roof), end, ...
      palette.tsv                   id, texture, flags of the ids used
      textures/minecraft/block/...  the pictures of these textures
      ready.json                    written last: only now is the folder complete
  status.json                       written by your uploader
  state2/                           used by the mod, leave it alone
```

`blocks.bin` is gzip, all numbers big-endian. One record per chunk:

| Bytes | Content |
|---|---|
| 4 + 4 | chunk x, chunk z |
| 3 × 256 × 2 | palette id per layer and column (`z * 16 + x`), 0 = empty |
| 3 × 256 × 2 | height (signed) |
| 3 × 256 × 4 | colour the texture is multiplied with (`0xRRGGBB`) |

Layer 0 is on top (water, glass, plants), layer 2 is the block that covers everything below. A palette line is `id <tab> texture <tab> flags` (1 = opaque, 2 = water, 4 = leaves). The ids belong to this update only, so map them to your own list by texture and flags. An update contains only chunks whose blocks or heights changed since the last one; a different shade of grass, leaves or water alone does not count.

`ready.json`:

```json
{ "format": 2, "world": "server_example.org", "shadow": 40, "shadowLength": 100, "tiles": 90, "manual": true }
```

`tiles` is the number of chunks; `manual` is `true` if the player pressed the button, `false` for live updates.

Since 0.8.9, `<dimension>/spalten.bin` may sit next to `blocks.bin` (gzip; per chunk: x and z as big-endian ints, then 32 bytes). Bit `z * 16 + x` (least significant bit of each byte first) is set for every column that changed while playing, so a website can send or redraw only those. A chunk that is not listed has to be compared as a whole. The file is optional: `blocks.bin` always holds the complete chunks.

## 3. What your uploader has to do

1. Look for `outbox/*/ready.json` every few seconds. Process folders oldest first, so that the newest tile wins.
2. Merge the chunks into your own data files (and rebuild the overview pictures for zooming out).
3. Upload, then **delete the processed folders**. Delete only after the upload worked.
4. Write `status.json` (write a temporary file and rename it):

```json
{ "state": "uploading", "percent": 63, "time": 1797175000, "tiles": 90 }
```

| Field | Meaning |
|---|---|
| `state` | `waiting`, `uploading`, `done` or `failed` |
| `time` | seconds since 1970, now |
| `percent` | optional, 1–100, shown in the game while uploading |
| `seconds` | optional, expected duration of the upload |
| `nextAt` | optional, for `waiting`: when you will upload (seconds since 1970) |
| `tiles` | optional, number of tiles (shown with `done`) |
| `message` | optional, up to 200 characters, shown with `waiting` and `failed` |

The mod reads this every two seconds, shows it at the top left and on the map, and tells you in chat when an upload is done or has failed. If tiles wait for 15 minutes without an answer, it says that nobody is picking them up.

## 4. What your website needs

- A map that can draw on coordinates, for example [Leaflet](https://leafletjs.com/) with `CRS.Simple`. One block = one unit keeps the math easy (`x` to the right, `z` downwards).
- Data files that cover several chunks (for example 16 × 16) and small overview pictures for zoomed-out views. Many static hosts limit the number of files, so never serve one file per chunk.
- Something that uploads: a script that copies to your web space, or commits to the repository of your page. If your host limits builds per month, wait some minutes between uploads and answer `waiting` with `nextAt`.
- A version number on the file addresses (for example `?v=<upload time>`), so that browsers do not keep showing old tiles.
