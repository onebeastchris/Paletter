# Permutation tags probe

`behavior_pack/` run on BDS 1.26.70.26 (preview, protocol 2259, Windows) as the only behaviour pack of a flat creative world,
one start (`PinnedProbes`; by hand: `capture creative-probe --version 1.26.70.26 --channel preview --addon <this directory>
--out <dir> --starts 1`). A recapture writes `capture.json`, `content-log.txt` and `custom_block_properties.nbt` (gzip,
`{blocks: [{name, properties}]}`) to `data/bds/1.26.70.26/permutation-tags`. The world's experiments are those
`capture.json` lists.

Every block has the state `paletter:flag` and one permutation on `query.block_state('paletter:flag') == true`:

| Block | Format | Top level | Permutation | Sent |
|---|---|---|---|---|
| `pt_control` | 1.26.60 | | `minecraft:light_emission` | the permutation's `components` |
| `pt_tags` | 1.26.60 | | `minecraft:tags: [paletter_a]` | the permutation's `blockTags: [paletter_a]`, no `components` |
| `pt_tags_both` | 1.26.60 | `minecraft:tags: [paletter_a]` | `minecraft:tags: [paletter_b]` | top level `blockTags: [paletter_a]`, permutation `blockTags: [paletter_b]` |
| `pt_tag_key` | 1.26.60 | | `tag:paletter:tag_a: {}` | rejected (content log: not in the schema) |
| `pt_tag_key_old` | 1.20.80 | `tag:paletter:tag_a: {}` | `tag:paletter:tag_b: {}` | `blockTags` at both levels, like `minecraft:tags` |
| `pt_dotted` | 1.26.60 | | `minecraft:tags: [paletter.dotted_tag]` | the permutation's `blockTags: [paletter.dotted_tag]`, no `components` |
| `pt_dotted_top` | 1.26.60 | `minecraft:tags: [paletter.dotted_tag]` | `minecraft:light_emission` | top level `blockTags: [paletter.dotted_tag]`, the permutation's `components` |

`tag:` components never reach the wire as components: an old format turns them into `blockTags`, the current one rejects
them. A tag with a `.` is accepted at both levels (no content log entry) and sent as written. Tags next to other
components in one permutation were not probed. `PermutationTagsTest` checks Paletter against every block but the
`tag:` ones.
