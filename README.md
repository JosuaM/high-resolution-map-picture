# High Resolution Map Picture

A client-side [Fabric](https://fabricmc.net/) mod for Minecraft Java Edition. It does two things, and you choose which:

1. **Share to a live web map.** Paste the line you got from the owner of a map, switch sharing on and play. What changes on the surface inside the map's areas appears on the website within about a second. One line can cover several maps of the same server (for example a main map and an event map): the mod finds out by itself which map your world belongs to, and you can pick one in the share panel if you like.
2. **A map in the game** (off until you switch it on, because it costs some performance): an overview of what you have seen, the shared map of the server on top, the other players of the map, and high-resolution PNG images of any rectangle, 1 to 128 pixels per block.

## What leaves your computer

- **Nothing** until you enter a line with `/map connect` or in the mod's share screen.
- **While sharing is on**, only on the server and in the worlds the owner of the map allowed, and only inside the map's areas: block name, height and biome colour of what you see from above (never pictures), your Minecraft name and UUID. If you enable `/map position on`, everyone who opens the web map can see your position.
- **Only if you choose to report an issue:** The Insel map server receives technical diagnostics (versions, status codes, and counters), not your chat, game logs, name, position or credentials in the report.
- **While the map in the game is open** and a line is set, it loads the map's data like a browser would (from the map server and its website). Nothing is loaded while the map is closed. There is a fixed limit of requests per day.
- The mod never downloads or runs updates. A map server may say that a newer version exists; you then see a link that you can open yourself.
- The line contains a key. Do not pass it on.

## Usage

- Press **K** (rebindable) or type `/map`. The first time it asks whether to switch the map on. Without it the mod only shares.
- In the map: drag with the left mouse button to move, scroll to zoom (close up you see the block textures), drag with the right mouse button to select a rectangle.
- The icons on the left open a panel: **picture** (resolution, shadows, render, gallery), **areas** (saved rectangles, gaps, heights), **view** (which layer and dimension is shown), **live areas** (the shared map of the website: connect, share, position, which map). The gear at the bottom holds the settings. Everything can be done there; the commands are optional.
- Other players and you are shown with their heads.
- **view** switches between the Nether roof and what is below it, and in other dimensions between the surface and a slice between two heights. Top and bottom are set with sliders. Slices are only recorded in your own map while chunks are loaded; nothing about them is shared.
- "Render image" saves the rectangle as a PNG (default 128 pixels per block) with a `.json` file of the same name. With the shared map it includes what others have built.
- **Gallery**: all rendered images in one list, with information, zoom and full screen.

| Command | What it does |
|---|---|
| `/map` | open the map |
| `/map help` | all commands |
| `/map on`/`off` | the whole mod: off records, shows and sends nothing |
| `/map connect <line>` | enter the line of a map and start sharing |
| `/map share on`/`off` | sharing |
| `/map position on`/`off` | whether others see where you are |
| `/map status` | whether sharing is running, and if not, why |
| `/map maps` | list the reachable maps you can contribute to |
| `/map maps refresh` | fetch the list of maps and their worlds again |
| `/map version` | show the installed mod version and an available update |
| `/map report` | send a diagnostic report to the Insel map server |
| `/map lobby set [map]` | mark the current world as the lobby (Insel admin key only) |
| `/map reset` | forget the line and start the mod afresh |
| `/map picture` | the image settings; `settings`, `gallery`, `folder`, `render x1 z1 x2 z2 [px]` |
| `/map area` | your areas; `gaps on [area]`/`off`, `height <area> <from> <to>`/`off`, `age on`/`off` |
| `/map view on`/`off` | the map in the game |
| `/map world` | what this world is called for the map (`main`/`own` if two worlds share an address) |
| `/map network` | a small diagram of what the mod sends and loads |
| `/map settings` | the settings |

An incomplete or unknown command is answered by the mod with the matching help.

## What it records

- **Seen from above only** (plus see-through layers like water, plants and glass). No interiors and no seeing through solid rock. Below a ceiling (the Nether) you choose a height, and the ground below it is recorded.
- Data is stored locally in `<Minecraft>/high-resolution-map-picture/`, images in its `exports/` folder.

## Coming from "Community Map Share"

That mod is now part of this one. Remove its file from your mods folder (the game does not start with both); your line is taken over.

## Huge images

One block can be rendered with up to **128 pixels** per side, so that you can zoom in until you see the single pixels of the textures. The price is size and time:

| Area in blocks | Pixels at 128 px per block | File size (about) | Render time (about) |
|---|---|---|---|
| 168 × 233 | 21,504 × 29,824 (641 megapixels) | 78 MB | 19 seconds (measured) |
| 1,000 × 1,000 | 128,000 × 128,000 (16 gigapixels) | 2 GB | 8 minutes |
| 10,000 × 10,000 | 1,280,000 × 1,280,000 | 200 GB | more than half a day |

The first line is a real render; the others are estimated from it and depend on your PC and the landscape. The progress and the remaining time are shown in the game.

> **Warning: do not open huge images with ordinary programs.** The Windows photo viewer, many image editors, browsers and even the preview in the file explorer can freeze or crash on pictures of this size (think of 100,000 × 100,000 pixels), because they try to hold every pixel in memory, which would be tens of gigabytes. Use the gallery inside the mod, or a viewer made for gigapixel images. If you only want to look at the picture, render with 8 to 32 pixels per block.

## Download

The jar of the newest version is in [`download/`](download/), together with `fassung.json` (version, Minecraft version, SHA-256). The same version for Minecraft 26.3 is next to it: `download/high-resolution-map-picture-mc26.3.jar`.

## Requirements

Minecraft Java 26.4.1 (Fabric Loader 0.20.0 or newer) or 26.3 (Fabric Loader 0.19.5 or newer), Fabric API and Java 25. Client only: there is nothing to install on the Minecraft server.

## Building

```
./gradlew build
```

The jar ends up in `build/libs/`. The core (`io.github.josuam.highresmap.core`) needs no Minecraft classes and has a self test: `./gradlew selfTest`.

## License

MIT, see [LICENSE](LICENSE).

---

This repository is mirrored automatically from the development tree. Every change to the mod appears here as a new commit.
