# Changelog

## Unreleased

Breaking changes since `main`:

- `Palette#itemComponentPacket()` is `Palette#itemRegistryPacket()`.
- `Paletter#latest()` is `Paletter#newest()`.
- `CreativeLayout#group(String)` and `CreativeEditor#group(String)` return `@Nullable` instead of `Optional`.
- `PaletteException`'s constructors are `@Internal`.
- Component vectors are Cloudburst's `Vector3f`; Paletter's own `Vec3` is gone.
- Behaviour values load by `BehaviourGroup` (`Paletter.Builder#behaviour(BehaviourGroup...)`); reading a key of a group
  that is not loaded throws.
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
(`ItemBehaviour.RARITY`, `ItemRarity`, `ItemValues#rarity`, read from the BDS server binary).
