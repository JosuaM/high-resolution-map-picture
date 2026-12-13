# Coupling High Resolution Map Picture with your own website

The mod has **no network code**. It writes map tiles into a folder; a program of yours (the *uploader*) puts them on your website and tells the mod how it went. That way nothing about any particular website is built into the mod, and you decide what gets published.

You do not need any of this if you only want images: leave "Website" switched off and use "Render image".

## 1. In the game

1. Press **K**, then "Areas & website".
2. Switch **Website** on.
3. Add at least one area (name and `x1 z1 x2 z2`, or select it on the map and save it as a preset) and tick **Web**. Only chunks inside these areas are written. Areas belong to the world or server they were created in and to the layer (Overworld, Nether, …).
4. Optional: your own **tile folder** (default `<Minecraft>/high-resolution-map-picture/web/`) and the **address** of your map page (for the "Browser" button).
5. Press **Update website** (or `/map web`), or switch on **Live update** (`/map live`) to write new and changed chunks automatically while you play.

## 2. What appears in the folder

```
web/
  outbox/
    2026-12-13_16.24.19.614/        one update (local time, sorts by age)
      overworld/12_-7.png           one chunk: chunk x = 12, chunk z = -7
      nether/3_4.png                other layers: nether-roof, end, ...
      ready.json                    written last: only now is the folder complete
  status.json                       written by your uploader
  state/                            used by the mod, leave it alone
```

- Every PNG is **512 × 512 pixels = one chunk (16 × 16 blocks) at 32 pixels per block**, north at the top. Blocks never recorded are transparent.
- The top left corner of `<cx>_<cz>.png` is at block `x = cx * 16`, `z = cz * 16`.
- An update contains only tiles that look different from the last time.

`ready.json`:

```json
{ "format": 1, "world": "server_example.org", "pixelsPerBlock": 32, "tiles": 90, "manual": true }
```

`manual` is `true` if the player pressed the button, `false` for live updates.

## 3. What your uploader has to do

1. Look for `outbox/*/ready.json` every few seconds. Process folders oldest first, so that the newest tile wins.
2. Paste the tiles into your map (and rebuild the smaller zoom levels).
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

- A map that can place image tiles on coordinates, for example [Leaflet](https://leafletjs.com/) with `CRS.Simple`. One block = one unit keeps the math easy (`x` to the right, `z` downwards).
- Tiles in several zoom levels. Do not serve one file per chunk for large areas: combine for example 2 × 2 chunks into one 1024 px image (WebP keeps them small) and halve them for each smaller level. Many static hosts limit the number of files.
- Something that uploads: a script that copies to your web space, or commits to the repository of your page. If your host limits builds per month, wait some minutes between uploads and answer `waiting` with `nextAt`.
- A version number on the tile addresses (for example `?v=<upload time>`), so that browsers do not keep showing old tiles.
