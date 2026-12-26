# Milo’s Map

Formerly called High Resolution Map Picture; settings and maps move over on the first start. Remove the old jar.

A client-side [Fabric](https://fabricmc.net/) mod for Minecraft Java Edition. It does two things, and you choose which:

1. **Share to a live web map.** Paste the line you got from the owner of a map, connect and play. What changes on the surface inside the map's public areas appears on the website within about a second; what you explore elsewhere is kept for members of the map. One line can cover several maps of the same server (for example a main map and an event map): the mod finds out by itself which map your world belongs to, and you can pick one in the share panel if you like.
2. **A map in the game** (off until you switch it on, because it costs some performance): an overview of what you have seen, the shared map of the server on top, the other players of the map, and high-resolution PNG images of any rectangle, 1 to 128 pixels per block.

## What leaves your computer

- **No map data** until you enter a line with `/map connect`, use the mod's share screen, or explicitly click a discovered connection offer.
- **Automatic connection offers:** while you have no connection line, joining a multiplayer server can make the mod download the public discovery index of this mod project and the public directories listed there. These requests contain no Minecraft name, UUID or key; as with every network connection, the contacted servers can of course see your internet address. The mod only reads the Minecraft server name and the remote address of the already existing connection. It does not resolve or contact the Minecraft server for this and sends no packet to it. Name and UUID are compared only inside your game with public member fingerprints. A fitting connection is only offered in chat; nothing connects automatically.
- **Only after you click such an offer**, the mod proves your Minecraft account to the map server with Mojang's player certificate and receives a personal connection line if the server confirms that you are a member.
- **While sharing is on**, only on the server and in the worlds the owner of the map allowed: block name, height and biome colour of what you see from above (never pictures), your Minecraft name and UUID. Inside the map's public areas this is visible to everyone. **What you explore outside them is shared too, always**, if the map offers it: only signed-in members of the map can see it. From lock zones of the map nothing is read or sent. Messages you write and lines you draw on the map are sent to the map server when you send or draw them. Your position is shown on the map too (outside the public areas to members only); the mod warns you once, and `/map position off` switches that off. With the position, the client-side AFK state is shown: after three minutes without input or head movement the mod sends only that one true/false state, never which keys or buttons were used.
- **Shared cave map** (maps that offer it, on by default, “Share caves” in the share panel): while you are under rock without sky light in the overworld, the mod also reports the cave floor within a few chunks around you, with its height, for the 40 blocks of height you are in. Only signed-in members of the map can see it, never the public; lock zones apply. Members can thereby see underground bases others have walked through.
- **History, death points, game time** (maps that offer it): the mod reports your own placed and broken blocks, coarse movement (at most one point every 15 seconds, only while your position is shown), where you died, and the time of day of the world. You and the team of the map can read your history; death points are on the map for members. The mod says this in chat when it connects.
- **Only if you choose to report an issue:** `/map report` first shows everything that would be sent, and nothing is sent until you press Send: versions and status, your player name, your mod list, system and graphics information, the settings of this mod, your note and the end of your game log. Chat lines, keys, tokens, IP addresses, e-mail addresses and user folders are removed beforehand. What your game wrote into the log besides that (for example server names or other player names) can still be in it. The Insel map server keeps reports for seven days; only the owner and team of the map and the developer read them. Without a connection line the report goes to the same Insel map server, without any login.
- **While the map in the game is enabled** and a line is set, it loads the map's data like a browser would (from the map server and its website), also in the background so that the area around you is current when you open the map. There is a fixed limit of requests per day.
- **Updates:** once per game start the mod asks this repository (`download/fassung.json` on GitHub, nowhere else) whether there is a newer version. It only downloads it when you click the button in chat or run `/map update`, checks the SHA-256 sum, and swaps the jar after the game has closed. A map server cannot make the mod download anything.
- **Biomes:** the map remembers the biomes your client already knows. While you share, they go to your map server, which shows them outside the areas of the map only to members.
- The mod is observational only: it never moves the player, clicks, changes the inventory or otherwise plays for you, and it sends no gameplay packets to the Minecraft server.
- The line contains a key. Do not pass it on.

## Usage

- Press **K** (rebindable) or type `/map`. The first time it asks whether to switch the map on. Without it the mod only shares.
- In the map: drag with the left mouse button to move, scroll to zoom (close up you see the block textures), drag with the right mouse button to select a rectangle.
- The icons at the top right open a panel: **sharing** (connect, share, position, live areas, mini mode), **picture** (resolution, shadows, render, gallery, saved rectangles, gaps) and **settings** (lighting, layers, height slice, joining a server at start). Everything can be done there; the commands are optional.
- A **right click** without dragging opens a small menu (copy coordinates).
- **Waypoints of the map** (while sharing is on): a tab and markers on the map, `/map waypoints <set>` copies a set into Xaero's Minimap if you have it (there it is named “[Online] <set>”), `/map coords` lists positions to copy. Your own Xaero waypoints are never overwritten and what you delete stays deleted. The team of a map creates and edits them on the map.
- **History**: your own routes, blocks, chests and deaths on the map. A copy stays on your PC (you can switch it off, export or delete it). While sharing is on, the map server keeps your history too: you see it, the team of the map can see it (every look is logged), only the team can delete it.
- **Inbox** (while sharing is on, members): messages between members, in the map or with `/map mail`; a chat line tells you about new ones. Messages are not private: the team of the map can read them, and after two days unread they may be passed on to Discord.
- **Drawing** (while sharing is on, members): pen, line and rectangle in colours on the map, visible to everyone with the same map; you can erase your own, the team all.
- **Tasks** (while sharing is on): a tab and markers on the map, “I'll do it” and checking off for members; helpers and the team create them. A list can be shown next to your inventory or pinned to the screen. Clicks on that list never reach the inventory.
- **Events and death points** (members): `/map event start <name>` and `stop` for the team; during an event the task list is shown at the inventory and deaths appear in chat. Where you died is kept as a point on the map until you or the team delete it.
- **Day and night:** a small sun or moon at the bottom right of the map with the time of the world.
- **Mini mode** for weak computers: no own map, no shared map, no lighting; position, block changes and chat notices keep running. Gaps from that time are not filled in later.
- With **Mod Menu** installed, its button opens sharing, settings and help without a world.
- **Lighting** (on by default, switch in the gear panel): height steps, pits and tree crowns stand out with soft shadows, in the game map and in rendered pictures.
- Other players and you are shown with their heads.
- **Xaero friends:** if Xaero's Minimap or World Map receives shared friends from a server, the map shows them too. These positions stay on your computer; nothing extra is sent to the Minecraft server.
- **view** switches between the Nether roof and what is below it, and in other dimensions between the surface and a slice between two heights. Top and bottom are set with sliders. Slices are only recorded in your own map while chunks are loaded; nothing about them is shared.
- "Render image" saves the rectangle as a PNG (default 128 pixels per block) with a `.json` file of the same name. With the shared map it includes what others have built.
- **Gallery**: all rendered images in one list, with information, zoom and full screen.

| Command | What it does |
|---|---|
| `/map` | open the map |
| `/map help` | all commands |
| `/map changelog` | what the last version with new features brought |
| `/map on`/`off` | the whole mod: off records, shows and sends nothing |
| `/map connect [line]` | open the connection screen, or enter the line of a map and start sharing |
| `/map join <host> <map>` | the command behind a discovered connection offer; asks for a personal line only after this explicit action |
| `/map status` | whether sharing is running, and if not, why |
| `/map maps` | list the reachable maps you can contribute to |
| `/map maps refresh` | fetch the list of maps and their worlds again |
| `/map mini [on/off]` | mini mode for weak computers |
| `/map autojoin [server/off]` | join this server once when the game has started (off by default, can be cancelled, never after a kick or disconnect) |
| `/map position on`/`off` | whether others see where you are (members see it everywhere) |
| `/map world` | the world ID the map owner needs; `main`/`own` corrects rare lobby detection mistakes |
| `/map version` | show the installed mod version and an available update |
| `/map update` | download the newest version; it replaces this one when the game has closed |
| `/map mail` | open your inbox (members of a map) |
| `/map tasks` | open the tasks of the map |
| `/map history` | your history: routes, blocks and chests |
| `/map event start <name>`/`stop` | team: start or end an event |
| `/map report` | preview a diagnostic report and send it to the Insel map server |
| `/map reset` | forget the line and start the mod afresh |

Everything with rectangles, pictures, heights, gaps, layers and the network display is in the panel instead of commands. `/map team …` for managing a map is only suggested and run while the connected map server recognises you as its owner or a team member; `/map team discover on` allows members to find the current world automatically and `/map team discover off` stops that again. An incomplete or unknown command is answered by the mod with the matching help.

## Minimap extras, own waypoints, Xaero import

- **Minimap** (`/map minimap`, then “More …”): rotate with your view, chunk grid, slime chunks (on servers enter the seed with `/map seed <number>`), biome, light level and time below it. Hold **H** to enlarge it.
- **Own waypoints and death points** work without a map server and stay on your computer: key **J**, right click on the map, or `/map point`.
- **Xaero:** the first time you join a server for which Xaero's World Map already has a map, the mod asks in chat whether to import it (overworld surface; only fills what your map has never seen).

## Shared cave map

On maps that offer it, members build a cave map together. Pick “Caves” at the top left of the big map and move the height slider below it: every place shows the highest cave floor under that height. Underground the minimap follows your height (minimap settings, “Cave map”, turns that off). On the website, signed-in members have the same slider. Servers that forbid the cave view (`milonocave`, see below) switch off recording, sending and viewing.

## Creatures

Monsters, animals, villagers and (optionally) items around you appear on the map and minimap with their faces, always smaller than player heads. `/map creatures` turns kinds on or off, switches between heads and dots and sets size and height range. Players are not part of this: they only appear if they share their location.

## Your own web map

Want the live web map for your own server? [**milos-map-server**](https://github.com/JosuaM/milos-map-server) sets up the website and the map server in your own free Cloudflare account (instructions in German).

## For server owners: switching features off

Send players a **system message** (a plugin, function, command block or console `tellraw`) that contains a code. A code is a word with `§` in front of every letter, so the message looks empty. It lasts until the player joins a world again; send it on every join. Player chat is never read.

| Word | Switches off |
| --- | --- |
| `milonomap` | the map and the minimap |
| `milonominimap` | the minimap |
| `milonoradar` | all creatures |
| `milonomonsters`, `milonoanimals`, `milonovillagers`, `milonoitems` | one kind of creature |
| `milonocave` | the view below a ceiling, height slices and the cave map |
| `milonowaypoints` | waypoints, death points and markers in the world |
| `milonoplayers` | other players on the map |
| `milonoslime` | slime chunks |
| `milofair` | creatures, cave view and slime chunks |
| `milonetherfair` | allows the cave view in the Nether despite the above |
| `miloreset` | allows everything again |

Example (no radar): `/tellraw @a {text:"§m§i§l§o§n§o§r§a§d§a§r"}`

Xaero's codes (`fairxaero`, `nominimap`, `resetxaero`, `…netherisfair`) and Xaero's status effects are honoured too, so servers that already restrict Xaero restrict Milo’s Map the same way. This relies on the client: it keeps honest players fair, it cannot stop a modified one (see [Disclaimer](#disclaimer)).

## What it records

- **Seen from above only** (plus see-through layers like water, plants and glass). No interiors and no seeing through solid rock. Below a ceiling (the Nether) you choose a height, and the ground below it is recorded.
- Data is stored locally in `<Minecraft>/milos-map/`, images in its `exports/` folder.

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

The jar of the newest version is in [`download/`](download/), together with `fassung.json` (version, Minecraft version, SHA-256). New versions are built only for the newest Minecraft version; older 26.3 files may remain in the download archive but are not updated anymore.

## Requirements

Minecraft Java 26.4.1 (Fabric Loader 0.20.0 or newer), Fabric API and Java 25. Client only: there is nothing to install on the Minecraft server. Older Minecraft versions are not supported by new releases.

## Building

```
./gradlew build
```

The jar ends up in `build/libs/`. The core (`io.github.josuam.milosmap.core`) needs no Minecraft classes and has a self test: `./gradlew selfTest`.

## Disclaimer

Milo’s Map is free software and comes **“as is”, without any warranty**. To the extent the law allows, the author is not liable for damage or other consequences of using it, including lost data or a ban from a Minecraft server.

- **You are responsible for following the rules of the server you play on.** Check whether maps, radar and cave views are allowed there.
- The server switches above only work with the unmodified mod. **The source is open, so anyone can change or remove them.** The author has no control over modified copies and is not responsible for them.
- Not affiliated with Mojang, Microsoft or Xaero.

*Deutsch:* Nutzung auf eigene Gefahr, ohne Gewähr. Für die Regeln des Servers ist jeder Spieler selbst verantwortlich. Für veränderte Kopien der Mod haftet der Autor nicht. Die gesetzliche Haftung bei Vorsatz und grober Fahrlässigkeit bleibt unberührt.

## License

MIT, see [LICENSE](LICENSE).

---

This repository is mirrored automatically from the development tree. Every change to the mod appears here as a new commit.
