# High Resolution Map Picture

A client-side [Fabric](https://fabricmc.net/) mod for Minecraft Java Edition. While you play, it remembers the surface of the world as seen from above and shows it as an overview map. Select any rectangle and render it as a high-resolution PNG image, up to 128 pixels per block, with the real block textures, relief, shadows and translucent water.

## What it does and does not do

- **Client only.** `"environment": "client"`, there is no server part.
- **No network code.** The source contains no HTTP, no sockets and no packets. Nothing is sent anywhere.
- **No mixins.** It does not interfere with the connection to the server or with the game; it only reads chunks the client has already loaded.
- **Surface only.** It stores what you see from above (plus see-through layers like water, plants and glass). No caves, no interiors, no ores, no seeing through walls.
- **2D from above only.**
- Data is stored locally in `<Minecraft>/high-resolution-map-picture/`, exports in `<Minecraft>/high-resolution-map-picture/exports/`.

## Usage

- Press **K** (rebindable) or type `/map` to open the overview. Dark areas have not been visited yet.
- Drag with the left mouse button to move, scroll to zoom, drag with the right mouse button to select a rectangle.
- "Render image" saves the rectangle as a PNG (2 to 128 pixels per block) together with a `.json` file of the same name (coordinates, scale).
- Without a mouse: `/map render x1 z1 x2 z2 [pixels per block]` and `/map folder`.
- Settings (resolution, shadow strength and length) are stored in `config/high-resolution-map-picture.properties`.

## Requirements

Minecraft Java 26.3, Fabric Loader 0.19.5 or newer, Fabric API and Java 25.

## Building

```
./gradlew build
```

The jar ends up in `build/libs/`. The core (`io.github.josuam.highresmap.core`) needs no Minecraft classes and has a self test: `./gradlew selfTest`.

## License

MIT, see [LICENSE](LICENSE).

---

This repository is mirrored automatically from the development tree. Every change to the mod appears here as a new commit.
