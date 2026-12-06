# Vanilla item override probe

`behavior_pack/` run on BDS 1.26.63.1 (protocol 2225, Windows) as the only behaviour pack of a flat creative world without
experiments, one start (`PinnedProbes`): three items, each in the format version the file names (apple 1.26.60, feather
1.10, control 1.26.60).

A recapture writes `raw_item_registry.nbt` to `data/bds/1.26.63.1/override`: the item registry the headless client captured
from the start game packet (`CaptureWriter`), gzip compressed typed NBT, `{items: [{name, id, componentBased, version,
data}]}`. The entries to look at are `minecraft:apple`, `minecraft:feather` and the custom control item
`paletter:override_item_control`. Read it with `Nbt.readGzip` of the tools module.

The first run of the pack also held overrides BDS rejected (`minecraft:stick` at 1.26.60, `minecraft:bread` at 1.16.100) and
some block overrides; they are not in this pack. What the probe showed is written down in `ItemOverrideTest`, which reads
only the apple entry.
