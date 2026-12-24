# Paletter

Paletter builds the item and block palettes a Minecraft: Bedrock Edition client expects. It bundles the vanilla data of
each supported Bedrock version, adds your custom items and blocks on top, and gives you the Cloudburst protocol objects
to send: the definition registries for the codec, the block properties for the start game packet, the item component
packet, the creative content packet and the voxel shapes packet. You describe content once, as version independent
keys; each palette turns those keys into what one client version needs.

It is written for projects that talk to Bedrock clients directly:

- [Geyser](https://github.com/GeyserMC/Geyser), which translates Java Edition content to Bedrock;
- anticheats such as Boar, which need the same block and item behaviour values as the server;
- Bedrock-only servers and proxies.

## Quick start

```java
// Content, described once for every client version
PaletteLayer content = PaletteLayer.builder("server")
    .item(CustomItem.builder("example:ruby")
        .component(Icon.of("ruby"))
        .component(ItemDisplayName.builder().value("item.example.ruby.name").build())
        .component(MaxStackSize.of(16))
        .menuCategory(CreativeCategory.ITEMS, "itemGroup.name.minerals")
        .build())
    .voxelShape("example:post", VoxelShape.ofBoxes("example:post", 6 / 16f, 0, 6 / 16f, 10 / 16f, 1, 10 / 16f))
    .block(CustomBlock.builder("example:post")
        .component(Geometry.builder().identifier("geometry.post").cullingShape("example:post").build())
        .component(MaterialInstances.builder()
            .all(MaterialInstances.InstanceOrAlias.define(MaterialInstances.Instance.builder().texture("post").build())).build())
        .component(Friction.of(0.1f))
        .menuCategory(CreativeCategory.CONSTRUCTION)
        .build())
    .overrideItem(BedrockItems.CAKE, item -> item.modifyComponents(MaxStackSize.of(1)))
    .build();

// One Paletter per application: policy and global content. build() compiles every served version with all it needs,
// so no later call waits for data (narrow them with versions(...); behaviour(false) if behaviour values are never read)
Paletter paletter = Paletter.builder()
    .fallbacks(Fallbacks.builder().itemType(BedrockItems.POPLAR_BOAT, BedrockItems.OAK_BOAT).build())
    .layer(content)
    .build();

// One palette per protocol version, compiled by build() and shared by every session on that version
Palette palette = paletter.palette(session.getCodec());
palette.applyTo(session.getPeer().getCodecHelper());   // item and block definitions
palette.applyTo(startGamePacket);                      // block properties, hashed block ids, experiments
palette.applyTo(resourcePackStackPacket);              // the same experiments, which the client reads here too

session.sendPacket(palette.voxelShapesPacket());       // always, before start game
session.sendPacket(startGamePacket);
session.sendPacket(palette.itemRegistryPacket());
session.sendPacket(palette.creativeContentPacket());

// Content written down elsewhere becomes a key: exactly as this palette's version has it, or also under renamed names
BedrockBlockState state = palette.blockState(nbt, Lookup.EXACT);   // null if absent
BedrockItemVariant variant = palette.itemVariant("minecraft:potion", 5, Lookup.RENAMED);

// Blocks and items are keys; the palette gives the ids for its version
int stone = palette.runtimeId(BedrockBlocks.STONE.defaultState());
BedrockItemType stoneItem = palette.itemOf(BedrockBlocks.STONE);   // a custom block owns its item, see CustomBlock#itemType()
ItemData apples = palette.encode(BedrockItemStack.of(BedrockItems.APPLE, 3));

// Behaviour values BDS uses but never sends to clients, of what the palette resolved
ResolvedBlock block = palette.resolve(BedrockBlocks.STONE.defaultState());
float friction = block.behaviour().getOrThrow(BlockBehaviour.FRICTION);
BlockShape collision = block.behaviour().getOrThrow(BlockBehaviour.COLLISION_SHAPE);
```

Runnable versions of this are in [`examples/`](examples) (`./gradlew :examples:run`): a Bedrock server, a translator
and an anticheat.

## Concepts

**Keys, registered entries and stacks.** A key names content and does not depend on a version: `BedrockBlockType`,
`BedrockBlockState`, `BedrockItemType` and `BedrockItemVariant` (a type plus an aux value; a type stands for its base
variant, aux 0; named variants have getters: `BedrockItems.BED.silver()`). Vanilla keys are generated constants
(`BedrockBlocks.STONE`); custom content gets its keys from `CustomBlock#type()` and `CustomItem#type()`. A registered
entry (`RegisteredItem`, `RegisteredBlockState`) is a key inside one palette, with its runtime id and components. A stack
(`BedrockItemStack`) is a variant with a count, NBT and the rest of what a client stack carries. Cloudburst's `ItemData`
only appears where a packet needs it, through `Palette#encode` and `Palette#decode`.

**Paletter, palettes and layers.** `Paletter` holds the settings shared by every version: data source, fallbacks, removed
vanilla items, experiments, creative ordering and global layers. `paletter.palette(...)` returns one immutable, thread
safe `Palette` per data version. A `PaletteLayer` is content only (custom items and blocks, overrides, creative edits,
tags, voxel shapes) and compiles against every version. `palette.extend(layer)` adds a short-lived layer, for example per
session; what the layer does not change stays the same object as in the base palette.

**Hashed block ids.** Paletter always uses hashed block network ids, so a block state has the same id in every version.

**Mapping against the newest version.** Map your content against the newest bundled version only. Older palettes adapt
changed block states and apply your `Fallbacks` to content they lack. Paletter ships no fallbacks: without one, missing
content becomes `minecraft:unknown`.

[docs/api.md](docs/api.md) covers lookups, components, the creative inventory, behaviour, voxel shapes, fallbacks,
experiments and previews.

## Where the data comes from

Every bundled file is generated by the tools in this repository from Bedrock Dedicated Server (BDS) captures, or from
third-party data checked against them, and says which command wrote it. Third-party data is used only where no BDS
capture exists yet and is labelled as such. What is kept by hand are the decisions around the data, each with its BDS
evidence or reason next to it: the component model's API choices and errata (`data/model/api.json`, `fixtures.json`),
the hand codecs (`HandCodecs`, `VisualCodecs`, `LookupCodecs`), the behaviour key table and the wire-only components
listed under Status.

Per-version provenance is in the generated reports:

- `data/bds/<build>/update-report.md`: what the update that imported a build captured, checked and changed. Versions
  imported before these reports existed descend from CloudburstMC/Data and Geyser's files, verified against BDS captures.
- [data/model/coverage.md](data/model/coverage.md): the component API against what BDS sends for every variant of every
  component.
- [data/behaviour/REPORT.md](data/behaviour/REPORT.md): which source decides each behaviour key in each version.
- `Palette#explain`, or `./gradlew :tools:run --args="dev inspect ..."`: one block state or item.

[docs/data-pipeline.md](docs/data-pipeline.md) explains how data is captured and generated.

## Installation

Published to `https://repo.opencollab.dev` as `dev.opencollab.paletter:paletter` and
`dev.opencollab.paletter:paletter-recipes` (brings `paletter` with it). Only snapshots exist so far (`1.0.0-SNAPSHOT`,
every push to `main`); a release waits for a Cloudburst protocol 3.0.0 release ([releasing.md](docs/releasing.md)).

```kotlin
repositories {
    maven("https://repo.opencollab.dev/main")
}

dependencies {
    implementation("dev.opencollab.paletter:paletter:1.0.0-SNAPSHOT")
    implementation("dev.opencollab.paletter:paletter-recipes:1.0.0-SNAPSHOT") // only for the vanilla recipes
}
```

Java 21 or newer.

## Status

Until the first release the API can change without a deprecation period.

Bundled versions ([versions.txt](paletter/src/main/resources/paletter/versions.txt)): 26.30, 26.40, 26.50, 26.60 and
the 26.70 preview (only with `Paletter.builder().previews(true)`). Known gaps:

- Biome definitions, entity identifiers and other data that is not about items or blocks are out of scope.
- `MiningSpeed`, `FrameCount`, `RenderOffsets` and `OnPlayerPlacing` are hand-written wire-only components that Geyser
  needs. They have no add-on JSON form and no BDS capture to check them against.
- Some behaviour keys only have a third-party source (CloudburstMC/Data).
- `renames.txt` is empty: no identifier renames between the bundled versions are known yet.

## Documentation

- [docs/api.md](docs/api.md): using the library, and what counts as API.
- [docs/architecture.md](docs/architecture.md): how the library is put together.
- [tools/README.md](tools/README.md): the tools, stage by stage.
- [docs/data-pipeline.md](docs/data-pipeline.md): BDS captures, code generation and CI.
- [docs/updating.md](docs/updating.md): maintainer runbook.
- [docs/benchmarks.md](docs/benchmarks.md): speed and memory figures.
- [docs/releasing.md](docs/releasing.md): releases.
- [Javadoc of `main`](https://opencollab-incubator.github.io/Paletter/latest/)

## Building

```
./gradlew build                 # library, tools, tests, Javadoc, examples, and the generated-code and data checks
```

Java 21. The `tools` module is never published. Attribution for the creator documentation the component API is derived
from: [data/model/ATTRIBUTION.md](data/model/ATTRIBUTION.md).
