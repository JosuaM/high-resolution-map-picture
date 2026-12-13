# High Resolution Map Picture

A client-side [Fabric](https://fabricmc.net/) mod for Minecraft Java Edition. While you play, it remembers the surface of the world as seen from above and shows it as an overview map. Select any rectangle and render it as a high-resolution PNG image, 1 to 128 pixels per block, with the real block textures, relief, shadows and translucent water. Plants, torches, slabs and other blocks that are not full cubes are drawn as seen from above.

## What it does and does not do

- **Client only.** `"environment": "client"`, there is no server part.
- **No network code.** The source contains no HTTP, no sockets and no packets. Nothing is sent anywhere.
- **No mixins.** It does not interfere with the connection to the server or with the game; it only reads chunks the client has already loaded.
- **Seen from above only.** It stores what you see from above (plus see-through layers like water, plants and glass). No interiors and no seeing through solid rock. In the Overworld and the End that means no caves. Below a ceiling (the Nether) you choose a height, and the ground below it is recorded, which includes cave floors there; the ceiling itself is a second layer.
- **2D from above only.**
- Data is stored locally in `<Minecraft>/high-resolution-map-picture/`, exports in `<Minecraft>/high-resolution-map-picture/exports/`.

## Usage

- Press **K** (rebindable) or type `/map` to open the overview. Dark areas have not been visited yet.
- Drag with the left mouse button to move, scroll to zoom, drag with the right mouse button to select a rectangle.
- The buttons along the top switch between all recorded layers (Overworld, Nether below your height, Nether roof, End, modded dimensions) without going there.
- Type a name to put it in front of the file name, and save name, area, resolution and layer as a preset for later.
- "Render image" saves the rectangle as a PNG (1 to 128 pixels per block, default 128) together with a `.json` file of the same name (coordinates, scale). File name: `name__layer__x1_z1_x2_z2__128px__date_time.png`; without your own name the world or server name stands first.
- Without a mouse: `/map render x1 z1 x2 z2 [pixels per block]` and `/map folder`.
- Everything you chose (resolution, shadows, height, name, selection, presets) is saved immediately in `config/high-resolution-map-picture.properties`.

## Download

The jar of the newest version is in [`download/`](download/), together with `fassung.json` (version, Minecraft version, SHA-256).

## Requirements

Minecraft Java 26.4, Fabric Loader 0.20.0 or newer, Fabric API and Java 25.

## Building

```
./gradlew build
```

The jar ends up in `build/libs/`. The core (`io.github.josuam.highresmap.core`) needs no Minecraft classes and has a self test: `./gradlew selfTest`.

## License

MIT, see [LICENSE](LICENSE).

---

This repository is mirrored automatically from the development tree. Every change to the mod appears here as a new commit.
