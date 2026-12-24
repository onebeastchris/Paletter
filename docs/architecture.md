# Architecture

For people changing Paletter. Usage is in [api.md](api.md); data, tools and code generation are in
[data-pipeline.md](data-pipeline.md).

## Modules

- `paletter/`: the library. Hand-written code is in `src/main/java`, generated code (component API, encoders, behaviour
  keys, vanilla constants) in `src/generated/java` in the same packages, bundled data in `src/main/resources/paletter`.
- `paletter-recipes/`: the optional recipes module.
- `tools/`: the BDS pipeline, the headless capture client, the component model and the generators. Never published.
- `examples/`: runnable examples.
- `data/`: BDS captures, the component model and the add-on packs run on BDS.

## Compiling a palette

`Paletter#palette(...)` asks `PaletteCompiler` for one `Palette` per data version: vanilla data, then one `extend` per
global layer. `Palette#extend(layer)` runs the same step for a session layer; every stage a layer does not change is
shared with the parent. Stages, in order:

1. **Blocks**: vanilla states, custom blocks (`internal.component.BlockCompiler`), block fallbacks, network ids, then
   voxel shapes (`internal.shape.VoxelShapeCompiler`: vanilla, the layers', the ones Bedrock derives for custom blocks).
2. **Items**: vanilla definitions, custom items (`ItemCompiler`), overrides, item fallbacks, block items, tags.
3. **Creative**: the layout and the packet.
4. **Output**: the `Palette`, its packets and its `PaletteReport`.

## Ids

- **Canonical ids** are dense ints for the newest bundled version, shared by every protocol and stored in a hidden field
  of the key. Custom content is appended after them.
- **Runtime ids** of blocks are state hashes (`BlockHashes#hash`), equal in every version, so palettes share one
  `RegisteredBlockState` per vanilla state.
- **Resolution** maps a canonical id to what an older version sends: exact, adapted, fallback or `minecraft:unknown`.
  **Forwarding** is the reverse: content of any bundled version maps to the newest canonical id, directly, through
  `renames.txt`, or adapted.
- Custom blocks are numbered by identifier, descending (`BlockIdOrder`).

No static map holds custom keys: a client can send any identifier, so nothing may grow per identifier.

## Bundled data

`paletter/src/main/resources/paletter/`: `versions.txt`, one gzipped NBT file per version (format in
`internal.data.PaletteDataCodec`), `properties.nbt` (component data stored once with its version range), the generated
`builds.txt` and the hand-written `renames.txt`; `PaletteDataSource#bundled()` reads them. Block states, voxel shapes and
behaviour values are generated classes (`internal.vanilla.blocks`, `internal.vanilla.shapes`,
`internal.behaviour.vanilla`), not data.

## Wire-only components

Wire fields without an add-on JSON source are hand-written final classes implementing the sealed `WireOnlyItemComponent`
or `WireOnlyBlockComponent` ([API evolution](#api-evolution)), encoded by `internal.component.WireOnlyWire`. To add one: write
the class, add it to `permits`, add a case to `WireOnlyWire` and a test to `WireOnlyComponentTest`.

## Recipes

- **A new Bedrock version:** [updating.md](updating.md).
- **Adding or fixing a component:** [updating.md](updating.md#d-a-new-or-changed-component).
- **Adding a layer feature:** add the builder method, accessor, Javadoc and `@since` to `PaletteLayer` (or
  `Paletter.Builder` for a policy), apply it in the matching `PaletteCompiler` stage, record changes in `PaletteReport`,
  and test it against every bundled version next to `LayerTest` and `CustomContentTest`.

## API evolution

The API is the packages exported by `module-info.java` plus the Cloudburst types in their signatures; `internal`,
`@Internal` (japicmp skips it) and `tools` are not. **What Bedrock defines is open, what Paletter defines is closed**: a
Bedrock update costs users deprecation warnings, not compile errors.

- Components and recipes are final classes with builders, not records; string values are open value classes, not enums.
- Sealed types Bedrock extends permit a non-public `Future...` sentinel so a `switch` needs a `default`.
- Generated names are locked by `data/model/api-history.json` and `constants-history.json`; renames keep `@Deprecated`
  delegates, removals keep `@Deprecated(forRemoval = true)` stand-ins until a major release.
- Builders: a `@NonNull` setter throws on null, a `@Nullable` one unsets, `setter(null)` never needs a cast; `build()` throws
  `IllegalStateException` for a missing required field. List fields have a `List` and a varargs setter. Component
  builders keep unset fields null until `build()` applies the defaults; `toBuilder()` sets only what differs from them.
- Content lifecycle: preview `@SincePreview`; release `@BedrockSince`; removed or renamed `@Deprecated` and
  `@BedrockUntil`, older palettes still serve it; out of the model a stand-in; retired by hand `forRemoval`; removed in
  the next major.
- Simple names are unique across the API; a generated collision prefixes the newcomer (`BlockDisplayName`).
- Each release names one Cloudburst build (`gradle/libs.versions.toml`); a minor release moves it only if the Cloudburst
  types in signatures stay binary compatible. Paletter hands out finished values, not Cloudburst builders.

## Behaviour and palette notes

- `Palette#blockOf`: layer override, then the Script API relation, then creative block states; items whose creative
  stacks carry no block (doors, signs, beds, ...) carry none, as BDS sends it.
- A custom block's plain item has runtime id `255 - block_id`; custom items get sequential ids in registration order.
- Vanilla behaviour values are generated code; a custom data source gets the bundled values of the same version.
  Sources and ranking: [data/behaviour/REPORT.md](../data/behaviour/REPORT.md).
- Toggles that encode the same component differently fail compiling, naming both: BDS was captured one toggle at a time.
- Deprecated components: what BDS accepts is decided by the format sweep of `update` (`spec-format/`); see the table in
  [api.md](api.md#deprecated-components).
