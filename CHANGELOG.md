# Changelog

## Unreleased

Breaking changes since `main`:

- `Palette#itemComponentPacket()` is `Palette#itemRegistryPacket()`.
- `Paletter#latest()` is `Paletter#newest()`.
- `CreativeLayout#group(String)` and `CreativeEditor#group(String)` return `@Nullable` instead of `Optional`.
- `PaletteException`'s constructors are `@Internal`.
- Component vectors are Cloudburst's `Vector3f`; Paletter's own `Vec3` is gone.
- Behaviour values: `BehaviourGroup`, `BehaviourKey#group()` and `Paletter.Builder#behaviour(BehaviourGroup...)` are
  gone: `build()` builds every key. `behaviour(false)` is unchanged: nothing is loaded, reading throws.
  `BlockValues#get` and `ItemValues#get` return the value boxed, null where none is known (they threw
  `IllegalStateException`); `getOrThrow` is the old `get`, and `has(key)` is gone (`get(key) != null`). Migrate
  `values.get(KEY)` to `values.getOrThrow(KEY)`: `float f = values.get(KEY)` still compiles, but throws
  `NullPointerException` where the value is unknown. Values are the components' value classes: `MOVEMENT_TYPE` is a
  `Movable.MovementType` (`"PushPull"` is `PUSH_PULL`), `MOVABLE_STICKY` a `Movable.Sticky`, `MAP_COLOR_TINT_METHOD` a
  `MapColor.TintMethod` (`stem` and `red_stone_wire` are values the component does not list), `USE_ANIMATION` a
  `UseAnimation.Value` instead of BDS's int id, and `ItemRarity` is gone for `Rarity.Value` (`RARITY`,
  `ItemValues#rarity`, which returns null where the rarity is not known).
- Component value forms read what is sent: `enabled()` of `SelectionBox`, `InteractButton` and `DestructibleByMining` is
  a `boolean` (default true), `InteractButton#text()` is `@NonNull` (default `"action.interact.use"`) and
  `DestructibleByMining.ItemSpecificSpeeds#item` is required. A value form combines with the other fields where the wire
  carries both (`CollisionBox`, `SelectionBox`, `InteractButton`); `build()` throws where it cannot (`DestructibleByMining`
  `enabled` with `secondsToDestroy`, the server-only `Flammable`, `DestructibleByExplosion` and `MapColor`'s rgb, `Icon`).
  Builders check the widest range any bundled version accepts; a version that takes less sends the bound with a report
  warning.
  ```java
  // before
  DestructibleByMining.of(false).secondsToDestroy();         // 0, while -1 was sent
  CollisionBox.builder().enabled(false).boxes(box).build();  // threw
  boolean shown = !Boolean.FALSE.equals(button.enabled());
  // after
  DestructibleByMining.of(false).secondsToDestroy();         // -1, as sent: indestructible
  CollisionBox.builder().enabled(false).boxes(box).build();  // sends enabled 0 and the box
  boolean shown = button.enabled();
  ```
- The item behaviour keys `ATTACK_DAMAGE`, `ARMOR_VALUE`, `TOUGHNESS`, `ENCHANT_VALUE`, `FURNACE_BURN_DURATION` and
  `FURNACE_XP_MULTIPLIER` are removed.
- Behaviour keys an add-on component sets are named after it: `TINT_METHOD` is `MAP_COLOR_TINT_METHOD`, `STICKY_TYPE`
  `MOVABLE_STICKY`, `MAX_DAMAGE` `MAX_DURABILITY`, `NUTRITION` `FOOD_NUTRITION`, `SATURATION_MODIFIER`
  `FOOD_SATURATION_MODIFIER` and `CAN_ALWAYS_EAT` `FOOD_CAN_ALWAYS_EAT` (key names likewise).
- `@ServerOnly#since()` and `#until()` are data version names (`"26.60"`), not protocol numbers.
- `CustomBlock.Permutation` accepts `BlockTags` (sent as the permutation's own `blockTags`, as BDS does).
- `Palette#encode` sends a stack's block state as `Palette#blockDefinition` does (configured `Fallbacks` applied), not
  the item's default block, where the version lacks the state.

Added: `Paletter.Builder#onInvalidContent`, `Paletter.Builder#protocols`, `Paletter#bundledNewest()`,
`Palette#encode(BedrockItemVariant, int, BedrockBlockState)`, `BlockPlacerIcon`, item rarity
(`ItemBehaviour.RARITY` as the component's `Rarity.Value`, `ItemValues#rarity`, read from the BDS server binary; null
where the rules or the base rarity are not known).
