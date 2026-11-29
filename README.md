# Image Maps (Fabric 1.21.8, server side only)

> [!IMPORTANT]
> This port of this mod was written fully by Claude Opus 5.5 and was supervised by me (eternity). 

Turns images into map art hung in item frames. Players do not need the mod: everything they get is a vanilla filled
map and vanilla item frames. Requires Fabric API on the server.

## Use

1. Put PNG, JPEG, GIF or BMP files in `config/imagemaps/images/` on the server (or use an http(s) URL).
2. `/imagemap create <size> <file or url>` gives you a glowing map named `Image: <name>`. That map is the placer.
   - `size` is `auto` (one map per 128 px, shrunk to fit the limits), `4` (4 wide, height from the aspect ratio),
     `4x3`, or `x3` (3 tall, width from the aspect ratio).
3. Right-click the block where the **top-left corner** of the image should go. The rest is placed automatically:
   - **Wall:** the image goes right and down from the clicked block.
   - **Floor:** the top of the image points the way you face, and it grows toward you and to your right.
   - **Ceiling:** the top of the image points back at you, and it grows away from you and to your right, so it reads
     upright when you look up.
4. If any spot is blocked (no solid block behind it, something in the way, an existing frame, spawn protection or the
   world border), **nothing is placed** and only you get a red chat warning saying how many spots are blocked, where
   the first one is and how much room the image needs.

Other commands: `/imagemap list` (images in the folder), `/imagemap reload` (re-read the config, permission level 3).

Survival players use up the placer when it places. Creative players keep it, so they can hang copies.

## Config (`config/imagemaps/config.json`)

| key | default | meaning |
| --- | --- | --- |
| `commandPermissionLevel` | 2 | who can use `/imagemap create` (0 means everyone) |
| `allowUrls` | true | allow http(s) sources |
| `maxDownloadBytes` | 16777216 | largest file read or downloaded |
| `maxSourcePixels` | 8192 | largest source width or height |
| `maxTiles` / `maxSide` | 100 / 16 | largest image in maps: total, and per side |
| `scaleMode` | fit | `fit` (transparent bars), `fill` (crop) or `stretch` |
| `dither` | true | Floyd-Steinberg dithering to the map palette |
| `glowFrames` | false | glow item frames |
| `invisibleFrames` | true | hide the frames so only the image shows |
| `fixedFrames` | false | frames that cannot be broken or turned |
| `consumePlacerInSurvival` | true | use up the placer in survival |

## How it works

The image is loaded and dithered off the main thread. Each 128x128 tile becomes a locked map (`data/map_<id>.dat`),
so the world never redraws it. The placer item stores the grid of map ids in its custom data. On right-click the mod
builds every frame first, checks each one with vanilla's own placement rule, and only adds them to the world if every
spot is free.

## Build and test

`build.sh <log> <tasks>` runs the locally installed Gradle 9.5.1 with JDK 21.

- `build`: the jar goes to `build/libs/imagemaps-1.0.0+mc1.21.8.jar`
- `runGameTest`: 6 server tests (sizes, palette, map storage, wall/floor/ceiling layout, no-room cases)
- `runClientGameTest`: a client joins a dedicated server, runs the command, right-clicks a wall, floors and ceilings,
  and tries an image that does not fit. Screenshots go to `build/run/clientGameTest/screenshots`.
- `prodCheck -Pprod_run=true`: starts a real Fabric dedicated server with the remapped jar, makes a 3x2 image from a
  file, hangs it with a fake survival player (glow, fixed, invisible frames), checks the no-room case and stops.
