# Using Paletter

Installation: [README](../README.md#installation). Every method is in the
[Javadoc](https://opencollab-incubator.github.io/Paletter/latest/); this page covers the concepts and the rules that
are not obvious from a signature.

## Getting started

```java
Paletter paletter = Paletter.builder().build();           // compiles every served Bedrock version
Palette palette = paletter.palette(codec.getProtocolVersion());   // one per client version, shared by all its sessions

palette.applyTo(codecHelper);              // item and block definitions
palette.applyTo(startGamePacket);          // block properties, hashed ids, experiments
palette.applyTo(resourcePackStackPacket);  // the same experiments

int stone = palette.runtimeId(BedrockBlocks.STONE.defaultState());
ItemData apples = palette.encode(BedrockItemStack.of(BedrockItems.APPLE, 3));
```

`paletter.palette(...)` throws `IllegalArgumentException` for a protocol whose data version is not served
(`paletter.supports(protocol)` asks first); a protocol newer than the newest data gets the newest palette. Send
`palette.voxelShapesPacket()` before start game, then `itemRegistryPacket()` and `creativeContentPacket()` after it.
Runnable versions: [`examples/`](../examples) (`./gradlew :examples:run`).

## Palettes and lookups

A `Paletter` holds what is shared by every version (data, fallbacks, experiments, layers); `Palette` is immutable and
thread safe. `build()` compiles everything up front; narrow it with `versions(predicate)` or `protocols(int...)`, and
switch behaviour values off with `behaviour(false)`. `palette.extend(layer)` adds a short-lived layer, for example per
session.

Blocks and items are keys (`BedrockBlockState`, `BedrockItemVariant`, ...): equal in every version, `equals` always works,
`==` also for vanilla constants and registered custom content. The palette turns a key into what its client needs. One rule
per kind of argument:

- **A key** gives what this palette sends, fallbacks applied, never null; it throws `IllegalArgumentException` where
  nothing can be sent. The `orElse` overloads return a default instead.
- **An identifier, NBT, state values or runtime id** gives what the palette itself has, never a fallback, null otherwise.
  Client data never makes a lookup throw.
- **A relation** (`blockOf`, `itemOf`, `experimentOf`) gives null where there is none.

| To | Use |
|---|---|
| key from client data | `blockState(NbtMap, Lookup)`, `blockState(identifier, values, Lookup)`, `itemVariant(identifier, aux, Lookup)`, `itemType`, `blockType` |
| ids and definitions | `runtimeId(state)`, `blockDefinition(state)`, `blockDefinition(int)`, `itemDefinition(String \| int)`, `blockState(int)` |
| what is sent, and why | `resolve(state)` / `resolve(variant)` (`ResolvedBlock`, `ResolvedItem`: `kind()` is `EXACT`, `ADAPTED`, `FALLBACK`, `DEFAULT` or `MISSING`), `resolveBlock(int)`, `explain(...)` |
| item stacks | `encode(BedrockItemStack)`, `encode(variant, count, state)`, `decode(ItemData)` |
| block and item relation | `blockOf(variant)`, `itemOf(blockType)` |

`Lookup.EXACT` accepts only content as written in the palette's own version; `Lookup.RENAMED` also maps content of older
versions forward. A value or combination the block lacks is no match: untrusted input is not reset to defaults.
A palette sees exactly what it has: content newer than its
version, removed with `removeItemTypes`, or behind a disabled experiment is null. Map your content on the newest palette.

Read runtime ids from the palette; never keep them across layers.

## Vanilla constants

`BedrockBlocks`, `BedrockStates`, `BedrockItems`, `BedrockPotionTypes` and `BedrockExperiments` (toggle ids as Strings)
are generated for the newest release and load nothing until used; string states are enums in `vanilla.state`.

```java
BedrockBlockState door = BedrockBlocks.WOODEN_DOOR.state()
    .with(BedrockStates.CARDINAL_DIRECTION, CardinalDirection.NORTH)
    .with(BedrockStates.OPEN_BIT, true)
    .build();
CardinalDirection facing = door.get(BedrockStates.CARDINAL_DIRECTION);
```

- Removed content keeps its constant, deprecated (`isAvailable()` false): palettes that have it send it, the others
  resolve it through the fallbacks. A renamed identifier keeps its old constant as an alias.
- An item is a type plus an aux, a `BedrockItemVariant`. Methods that mean one item take a variant or a type (a type
  stands for its base variant); methods where a type could mean all its variants take only a variant, and the whole type
  has a method of its own name (`Fallbacks.Builder#item` / `itemType`, `ItemMatcher.of` / `anyVariantOf`).
- `type.variant(aux)` is never null. Named variants have getters: `BedrockItems.POTION.withEffect(...)`,
  `BedrockItems.BED.silver()`.

## Custom content and components

Custom items and blocks use Bedrock's add-on component model as generated Java: one final class per component
(`minecraft:durability` is `Durability`), made with `builder()` or `of(...)`, read with record-style accessors. Field names
are the add-on JSON keys in camelCase; wherever the model takes a block or item name, vanilla constants work. Builders
apply the documented defaults and check the widest range any bundled version accepts; a palette whose version takes less
sends the bound with a report warning. A value form reads from its accessors what is sent
(`DestructibleByMining.of(false).secondsToDestroy()` is -1); it combines with other fields where the wire carries both
(`SelectionBox.builder().enabled(false).origin(...)`), and `build()` throws where it cannot. Content goes into a
`PaletteLayer`, given to `Paletter.Builder#layer` or `Palette#extend`.

```java
CustomBlock lamp = CustomBlock.builder("example:lamp")
    .property(BlockProperty.bool("example:lit"))
    .trait(PlacementDirection.builder().enabledStates(PlacementDirection.EnabledStates.CARDINAL_DIRECTION).build())
    .component(Geometry.of("minecraft:geometry.full_block"))
    .permutation("q.block_state('example:lit')", LightEmission.of(10))
    .menuCategory(CreativeCategory.CONSTRUCTION)
    .build();
PaletteLayer content = PaletteLayer.builder("server").block(lamp).build();
```

- A custom block owns its item: `CustomBlock.Builder#item` takes `BlockItem.SIMPLE`, `NONE` or `BlockItem.custom(...)`. A
  replacing item written as a separate `CustomItem` must be registered in the same layer, or compiling throws
  `PaletteException`.
- A field that cannot be sent in a palette's protocol is left out with a report warning; compiling never fails because of
  the Bedrock version.
- `Slot.of("slot.armor.new")`: string values are open, a value newer than Paletter works. `@Deprecated` with
  `@ReplacedBy` names the replacement.
- For a wire field Paletter does not model, `RawItemComponent.of(key, nbt)` and `RawBlockComponent.of(key, nbt)`
  (`@Experimental`) merge NBT after every other component, so their keys win. Nothing checks raw NBT against a version.
- `PaletteLayer.Builder#overrideItem` changes a vanilla item: `replaceComponents` has BDS's shape, `modifyComponents`
  merges. Overrides are `@Experimental`.

### Deprecated components

A deprecated component keeps its class (`@Deprecated`, `@ReplacedBy`) only if BDS sends something for it at some format.
Otherwise it has no class and the Javadoc of `BlockComponent` / `ItemComponent` lists it as retired.

| Component | Replacement | Class | State |
|---|---|---|---|
| block `minecraft:block_light_absorption` | `light_dampening` | kept | BDS upgrades it at formats 1.10.0 to 1.16.100 |
| block `minecraft:block_light_emission` | `light_emission` | kept | BDS upgrades it at formats 1.10.0 to 1.18.10 |
| block `minecraft:bone_visibility` | the `bone_visibility` field of `geometry` | retired | rejected at every format |
| block `minecraft:breathability` | none documented | retired | rejected at every format |
| block `minecraft:destroy_time` | `destructible_by_mining` | kept | BDS upgrades it at older formats |
| block `minecraft:explosion_resistance` | `destructible_by_explosion` | retired | not on the wire (white-box: no such component; `destructible_by_explosion` is server only) |
| block `minecraft:queued_ticking` | `tick` | retired | not on the wire (white-box: `network: false`) |
| block `minecraft:random_ticking` | none documented | retired | not on the wire (white-box: `network: false`) |
| block `minecraft:unit_cube` | none documented | retired | rejected at every format |
| item `minecraft:chargeable` | `use_modifiers` | retired | accepted at formats 1.20.30 and 1.20.40, nothing sent |
| block and item `minecraft:custom_components` (the list of names) | the object form | not generated | accepted up to format 1.21.80; the API offers only the object form |
| item `minecraft:render_offsets` | none documented | kept (hand-written `RenderOffsets`) | nothing sent at any format; kept for what the client takes from it (Geyser's render offsets) |
| item `minecraft:seed` | `block_placer` | retired | sent only inside an old-style item (formats below 1.16.100), which Paletter does not write |
| item `minecraft:use_duration` | `use_modifiers` | kept | BDS upgrades it from format 1.20.20 on |
| item `minecraft:weapon` | `damage`, `cooldown`, `durability` | retired | accepted at formats 1.20.30 and 1.20.40, nothing sent |

## The creative inventory

`CreativeLayout` holds, per category, ordered `CreativeGroup`s and loose `CreativeItem`s. Layers edit it relative to
existing content:

```java
PaletteLayer.builder("server").creative(editor -> {
    editor.insert(stack).after(ItemMatcher.id("minecraft:hopper_minecart"));
    editor.move(ItemMatcher.namespace("example")).loose(CreativeCategory.ITEMS);
    editor.remove(ItemMatcher.of(BedrockItems.EMPTY_MAP.variant(2)));
});
```

- A custom item or block has a `menu_category` (`ItemMenuCategory`, `BlockMenuCategory`); as in BDS it alone decides
  whether it is in the creative inventory: absent or category null means not in it. `menuCategory(CreativeCategory[, group])`
  is a shortcut. A block and the item that replaces its item each have their own.
- `CreativePlacement` (`DEFAULT`, `FIRST`, `after`, `before`, `afterAnyVariantOf`, `beforeAnyVariantOf`) only moves within
  the category and group; an anchor that matches nothing falls back to the default with a report warning.
- `CreativeOrdering` (on `Paletter.Builder`) decides order, never presence; the default `BDS` puts add-on content where
  BDS does.

## Fallbacks and experiments

Content an older version lacks resolves to a fallback for that version, a fallback for every version, then
`minecraft:unknown`. `Fallbacks.NONE` turns the default off; Paletter ships no fallbacks.

```java
Fallbacks fallbacks = Fallbacks.builder()
    .block(BedrockBlocks.ICICLE, BedrockBlocks.STONE)
    .itemType(version, BedrockItems.POPLAR_BOAT, ItemFallback.of(BedrockItems.BIRCH_BOAT))
    .block(version, BedrockBlocks.POPLAR_LOG, BlockFallback.of(BedrockBlocks.BIRCH_LOG).forced())
    .build();
```

`itemType` covers every variant, `item(variant, fallback)` one variant (checked first); `.forced()` replaces content even
in versions that have it. `./gradlew :tools:run --args="dev fallback-gaps"` lists what each older version lacks.

Content a version only has behind an experiment toggle is missing by default: lookups do not find it, it resolves
through the fallbacks and creative leaves it out. `experiments("y_2026_drop_3")` enables a toggle in every version,
`experiments(version, ...)` in one, `allExperiments()` every toggle that gates content (not `voxel_shapes`, which needs
`experiments("voxel_shapes")`). `paletter.experimentStatuses(version)` lists a version's always-on, current and retired
toggles.

`palette.sentExperiments()` is what that palette's clients get and what `applyTo` adds to the start game and resource pack
stack packets: the always-on toggles plus the enabled current ones. A toggle the version does not have current is dropped
with a report line, so one list serves every version.

```java
Paletter paletter = Paletter.builder().experiments(BedrockExperiments.UPCOMING_CREATOR_FEATURES).build();
List<String> toSend = paletter.palette(protocol).sentExperiments();
```

Preview versions are served only with `previews(true)`; API only a preview has is `@SincePreview` and outside the
compatibility promise. Every other palette resolves a preview-only constant through the fallbacks.

## Behaviour

Behaviour values are what BDS uses but never sends: friction, destroy time, shapes, light, max stack size, ... They belong
to a palette and are read from a resolution.

```java
float ice = palette.resolve(BedrockBlocks.BLUE_ICE.defaultState()).behaviour().getOrThrow(BlockBehaviour.FRICTION);
BlockShape stairs = palette.resolve(state).behaviour().getOrThrow(BlockBehaviour.COLLISION_SHAPE);
Integer eating = palette.resolve(BedrockItems.BOW).behaviour().get(ItemBehaviour.USE_DURATION); // null: native code
Movable.MovementType piston = palette.resolve(state).behaviour().getOrThrow(BlockBehaviour.MOVEMENT_TYPE); // PUSH_PULL, ...
```

- Keys are the constants of `BlockBehaviour` and `ItemBehaviour`, typed by whose values they read. A resolution carries
  the values of what is sent: a fallback state has its replacement's values. Compare resolutions with `equals`.
- Where no value is known, `get` returns null, `getOrElse(key, fallback)` the fallback, and `getOrThrow` throws
  `IllegalStateException` saying why. `getOrThrow` and `getOrElse` of a number or boolean key are not boxed; `get` is
  (one shared box per value, so it allocates nothing either). `explain(key)` is one line for debugging, not a format to parse.
- Values Bedrock may add to are the value classes of the components, not enums: `Movable.MovementType`,
  `Movable.Sticky`, `MapColor.TintMethod`, `UseAnimation.Value`, `Rarity.Value` (`of(...)` gives one Paletter does not know).
- Custom blocks and items answer from their components (`Friction`, `LightEmission`, `CollisionBox`, ...); a key without its
  component gets the BDS default.
- `ItemBehaviour.RARITY` is an item's base rarity. A stack's rarity is `rarity(enchanted, tag)`: BDS's rules of the
  palette's version (skulls, the ominous banner, the step up of an enchanted stack); null if the rules or the base
  rarity are not known. Items BDS names at run time have no base rarity.

```java
Rarity.Value rarity = palette.resolve(BedrockItems.DIAMOND_SWORD).behaviour().rarity(true, null); // RARE, null if unknown
```

`build()` builds the values of every served version (about a megabyte each) and `extend()` those of a layer's own
content, so no read builds or loads anything. `behaviour(false)` loads nothing: resolutions work, reading a value throws
`IllegalStateException`.

## Voxel shapes

Voxel shapes are culling shapes (the faces a block hides of its neighbours), not collision shapes (those are behaviour
keys). Layers add custom ones that custom blocks name in `minecraft:geometry`:

```java
PaletteLayer.builder("content")
    .voxelShape("example:post", VoxelShape.ofBoxes("example:post", 6 / 16f, 0, 6 / 16f, 10 / 16f, 1, 10 / 16f))
    .block(CustomBlock.builder("example:post")
        .component(Geometry.builder().identifier("geometry.post").cullingShape("example:post").build())
        .build());
```

`palette.voxelShapesPacket()` is what BDS sends for the same content, including shapes derived for custom blocks. Send it to
every client before start game, also without custom shapes. In 26.30 the vanilla shapes are behind the `voxel_shapes`
experiment.

## Recipes

The optional `paletter-recipes` module has the vanilla crafting, smelting, smithing and brewing recipes of each data
version and encodes them for a palette.

```java
VanillaRecipes vanilla = VanillaRecipes.of(palette.version());
CraftingData data = CraftingData.builder(palette)
    .recipes(vanilla.recipes()).potionMixes(vanilla.potionMixes()).containerMixes(vanilla.containerMixes())
    .build();
data.applyTo(craftingDataPacket);
```

`build()` never throws. A recipe with an item the palette lacks, a tag without items or a missing result block state is
dropped, as BDS drops it: `data.dropped()` lists them and `data.netId(recipe)` is -1. Equal recipes added twice are
encoded once. `data.recipe(netId)` resolves the recipe network id of a client's crafting request (null for no recipe), so
keep the `CraftingData`: it holds its recipes. `Ingredients.tagOf(palette, items, unobtainable)` finds the item tag whose members are exactly a set of
items, to send an ingredient as one tag.

## Errors and reports

Layers given to `Paletter.builder()` are startup configuration: a problem throws `PaletteException` from `build()`;
`Palette#extend(layer)` throws one too and changes nothing. Duplicate identifiers and block runtime ids are rejected.
`PaletteException#version()`, `#layer()` and `#identifier()` say where. A configuration wrong in itself is an
`IllegalArgumentException`.

To keep going without content that cannot compile, `onInvalidContent` drops each invalid custom item or block (with the
items that place a dropped block) and passes its `PaletteException` to you:

```java
Paletter.builder().layer(content).onInvalidContent(e -> log.warn("dropped {}", e.identifier(), e)).build();
```

`PaletteReport` lists what was adapted, replaced or dropped per version: each `Entry` has a level, a `code()` to filter
by (constants of `PaletteReport`; later releases may add codes), a `subject()` and a message for people.
`Paletter.Builder#reports` receives the report of every compiled palette; the default logs to the `System.Logger`
`dev.opencollab.paletter`. `failOn(predicate)` makes matching entries fatal. `unknownBlocks()` and `unknownItems()` list
the newest content the version lacks and no specific fallback covers.

## Compatibility

Until 1.0 any build may change or remove API. From 1.0 a minor release is binary and source compatible, except for what a
`default` handles: a new variant of a sealed type Bedrock extends (`ItemComponent`, `Recipe`, ...) and a new constant of a
vanilla state enum, so `switch` over them needs a `default`. Outside the promise: `@Internal`, `@Experimental`,
`@SincePreview` and `dev.opencollab.paletter.internal`. Cloudburst types in signatures follow Cloudburst's compatibility;
each release names one Cloudburst build.

Everything else: [Javadoc](https://opencollab-incubator.github.io/Paletter/latest/).
