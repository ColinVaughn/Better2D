# Better2D

Better2D makes dropped items cheaper to draw. Each item model is uploaded to the GPU once, and all copies of it are
drawn together with instancing. This covers flat items, blocks, glass, chests, banners, shields, glowing items and most
items from other mods.

- Client-side only, for Minecraft 1.21 and 1.21.1 on NeoForge
- No dependencies
- Works with Sodium, Iris shader packs, and resource packs that replace item shaders

To turn it off, set `enabled=false` in `config/better2d.properties` and restart the game.

## Limitations

Vanilla draws an item itself when Better2D can't reproduce it. The main cases:

- the GPU does not support instanced arrays
- the item's renderer throws while being recorded, draws to another framebuffer, or uses its own shader or unusual GL state
- the item's renderer has already uploaded a model of more than 512 vertices, which is cheap to draw as it is

No vanilla item needs this on a GPU with instanced arrays.

Dropped items, banner patterns and glint that vanilla hides behind dropped or held glass are visible with Better2D.
With Iris installed and no shader pack active, item shadows show behind glass.

## Building

Gradle needs Java 25. Run `./gradlew buildAndCollect`; the jars go to `build/libs/<version>/`.

To add a Minecraft version, add a `match(...)` line in `settings.gradle.kts` and its block in
`stonecutter.properties.toml`.

## Benchmark

```sh
./bench.sh flat
PACK=<file in run/shaderpacks> ./bench.sh mixed
```

The script builds a test world and renders the same frozen frame with the mod off and on. Frame times, screenshots, a
pixel diff and JFR recordings go to `run/better2d-bench/`. If the "other programs" figure is above one or two cores, the
timings are unreliable. Release jars do not include the benchmark.

The scenes are listed in `bench.sh`. To test with other mods, put them in `run/mods`; the `modded` scene drops their
items, and `PACK` needs Iris and Sodium there.

Extra options go in the second argument, for example `./bench.sh mixed "-Dbetter2d.bench.glow=true"`:

| Option (`-Dbetter2d.bench.<name>=`) | Effect |
|---|---|
| `odd=true` | Uses renderers that only other mods would have, and adds armor stands wearing items |
| `glow=true` | Makes a third of the items glow |
| `hook=true` | Simulates a mod with code in `ItemEntityRenderer` |
| `tilt=true` | Simulates a mod that changes the pose of items; add `tumble=true` or `squash=true` to vary it |
| `nested=true` | Draws the level inside itself, like a portal |
| `fabulous=true` | Uses Fabulous graphics |
| `reload=true` | Compares after a resource reload |
| `namespace=<mod id>` | Drops only items whose mod id starts with this (`modded` scene) |
