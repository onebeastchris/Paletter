# tools

Captures Bedrock data from BDS and turns it into what the library ships. Never published. One command line:
`./gradlew :tools:run --args="<command> ..."`; packages and command groups follow the stages below.
Details: [docs/data-pipeline.md](../docs/data-pipeline.md), runbook: [docs/updating.md](../docs/updating.md).

```mermaid
flowchart LR
  acquire["acquire<br/>BDS zips, builds.json"] --> capture["capture<br/>run BDS: dumps, client, add-ons, probes"]
  capture --> bds[("data/bds/&lt;build&gt;")]
  docs[(creator docs)] --> model["model<br/>components.json, mappings.json"]
  bds --> model
  model --> capture
  bds --> importer["importer<br/>bundled .nbt, captures.nbt"]
  model --> generate
  importer --> generate["generate<br/>src/generated"]
  importer --> jar[[jar]]
  generate --> jar
  verify["verify<br/>checks, diffs, reports"] -.-> bds & importer & generate
  pipeline["pipeline<br/>update, recapture, daily"] -.-> acquire & capture & importer & generate & verify
```

| Stage | Package | In | Out | Commands |
|---|---|---|---|---|
| Acquire | `acquire` | minecraft.net, BDS-Versions, `data/bds/builds.json` | the zip cache, `builds.json`, `builds.md`, the library's `builds.txt` | `builds`, `ci bds` |
| Capture | `capture` (stages of `update`), `capture.client` (headless client), `capture.bds` (Script API dump, docgen), `capture.addon` (spec and creative add-ons), `capture.behaviour`, `capture.shape` (probes) | a BDS server, `data/addons`, `data/model` | `data/bds/<build>/` | `update`, `capture …` |
| Model | `model` (componentApi source set), `model.docs`, `model.infer` | the creator docs at a pinned commit, the spec captures, `data/model/fixtures.json` | `data/model/components.json`, `mappings.json`, `bds-feedback.json`, `coverage.md` | `model docs\|infer\|retire` |
| Import | `importer`, `importer.behaviour` | `data/bds/*` | `paletter*/src/main/resources/paletter/*.nbt`, `data/behaviour/captures.nbt`, `data/model/variant_names.txt` | `import …` |
| Generate | `generate.component` (componentApi source set), `generate.constants`, `generate.blocks`, `generate.behaviour`, `generate.shape` | `data/model`, the bundled data, `captures.nbt` | `paletter*/src/generated` | `generate …`, Gradle `generate*` |
| Verify | `verify`, `verify.whitebox` | the committed data and code, BDS's binary | exit codes, `update-report.md`, `whitebox-coverage.md` | `verify …`, Gradle `check*` (part of `./gradlew build`) |
| Pipeline | `pipeline` | all of the above | the daily data pull request, a full recapture | `update`, `ci daily\|recapture` |
| Command line | `cli` | | | `--help` |

Run by hand, not on the way to the jar: `verify cloudburst|data-diff|bds-compare|recipes-diff|compare` (comparisons),
`verify whitebox|whitebox-coverage|bds-inventory` (what the binary can send; `bds-inventory` reads docgen), `dev inspect|export|blocks-export|baseline|fallback-gaps`
(dumps of the bundled data), `capture client|experiments|addon`.

`componentApi` is its own source set: it builds without the library, so the component API can be generated while the
library does not compile.
