# Better2D

Better2D makes dropped items cheaper to draw. Each item model is uploaded to the GPU once, and all copies of it are
drawn together with instancing. This covers flat items, blocks, glass, chests, banners, shields, glowing items and most
items from other mods.

- Client-side only, for Minecraft 1.21 and 1.21.1 on NeoForge
- No dependencies
- Works with Sodium, Iris shader packs, and resource packs that replace item shaders

To turn it off, set `enabled=false` in `config/better2d.properties` and restart the game.

## Fabric support

Fabric support has been dropped. If you want it, you can fork the repo, revert commit
[`8ce5a30`](https://github.com/ColinVaughn/Better2D/commit/8ce5a30), and release it yourself. The MIT license allows it,
just keep the license notice in there.

```sh
git revert 8ce5a30
```

My other mods will also drop Fabric support later. Doing it here took very few code changes.

AI was used for automated testing: compatibility with other mods, crashes, and performance. Replacing rendering is
technically challenging and requires a lot of linear algebra and some Calc 3 vector math, and getting any of it wrong
would cause incorrect rendering and crashes.

The Fabric Discord is toxic. They yap about everything, but clearly AI-generated UIs are ignored.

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
| `billboard=true` | Makes items with their own renderer face the camera (`special` scene); add `opaque=true` to leave out see-through ones, which vanilla does not sort among each other |
| `hook=true` | Simulates a mod with code in `ItemEntityRenderer` |
| `tilt=true` | Simulates a mod that changes the pose of items; add `tumble=true` or `squash=true` to vary it |
| `nested=true` | Draws the level inside itself, like a portal |
| `fabulous=true` | Uses Fabulous graphics |
| `reload=true` | Compares after a resource reload |
| `namespace=<mod id>` | Drops only items whose mod id starts with this (`modded` scene) |
