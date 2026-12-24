# Maintainer update guide

Runbook for the recurring jobs; reasons and details are in [data-pipeline.md](data-pipeline.md). Tools run as
`./gradlew :tools:run --args="<command> ..."` (`--help` lists the commands). Captures need Windows BDS: the committed
captures are from Windows and `update` refuses another platform.

`--version` is a BDS build number, `--channel release|preview` its channel, `--data-version` a bundled data version such
as `26.60`. A check that finds committed output stale, and any command that compares, exits with 1.

Generated code and data (`.github/generated-paths.txt`) are committed by github-actions[bot] only: run the generators
locally to test, but don't commit their output. `regenerate.yml` commits it onto the pull request, or onto a branch you
start it on (`gh workflow run regenerate.yml --ref <branch>`, also in a fork), and the build fails a pull request whose
own commits change it. A build whose captures were made with an older add-on is listed in the update
report (`data/bds/<build>/addons.json`): recapture it.

| Gradle task | Command |
|---|---|
| `inferMappings` | `infer` |
| `checkMappings` | `verify mappings --strict` |
| `generateModel` | `docs` (`-Pdocs=<minecraft-creator checkout>`) |
| `generateAddon` | `addon --out build/spec-addon` |
| `generateComponentApi`, `checkComponentApi` | `generate components`, `verify components` |
| `generateConstants`, `checkConstants` | `generate constants`, `verify constants` |
| `generateBehaviour`, `checkBehaviour` | `generate behaviour`, `verify behaviour` |
| `generateBlocks`, `checkBlocks` | `generate blocks`, `verify blocks` (`dev blocks-export --out <dir>` writes the palettes as data) |
| `checkVoxelShapes` | `verify voxel-shapes` |

## a. A new BDS release or preview appeared

`bds-data.yml` captures new builds daily ([The daily check](data-pipeline.md#the-daily-check)). New data becomes a pull
request from `bds-data/<channel>`; a failure becomes an issue. If the patch changes an add-on input (`components.json`,
`fixtures.json`, `bds-feedback.json`) the pull request says so: label it `recapture` before merging
(section b).

Reviewing the pull request:

1. Read the first line of the report (PR body, also `data/bds/<build>/update-report.md`). Only "Needs attention" matters
   first; each item says what to do.
2. A new protocol is imported as a new data version (`versions.txt`). Review the wire-format changes in `data/model`
   (`mappings.json`, `coverage.md`) and the regenerated component API: a changed wire shape is never automatic.
   `mappings-evidence.json` only explains `mappings.json`.
3. A new version's palette becomes a change class of the generated block definitions
   (`internal.vanilla.blocks/BlockChanges<version>`). BDS sends no palette, so the state order of a new or changed block
   is inferred (`ReferencePalette`): those lines say `state order inferred, not observed` and the report lists them
   ("Inferred state order"). Check them against CloudburstMC/Data once it has the version, and the "Block numbering" check.
   A `redefine` line or a removed block is BDS doing something new. A "Block definitions" FAIL is a tools bug (or a
   hand-made version file); BDS doing something new shows as creative block ids the computed hashes do not resolve.
4. Check the regenerated constants and `data/model/constants-history.json`; they are committed together. New names that
   collide or are invalid fail generation until `data/model/constant-names.txt` names them
   (`blocks|items|states|enums <key> <name>`).
5. `./gradlew build` must be green.
6. Merge. Decisions the report lists stay manual; exit code 2 means "written, decisions open".

When it reports decisions or FAILs:

- Reproduce locally: `update --channel release --version <build> --verify-only` (writes nothing, exit 1 on any
  difference), or without `--verify-only` to write. `--keep-server` keeps the BDS run.
- A decision is work for you (new constant names, a linked field, a gap); a FAIL stops the import. Fix the model or code,
  never edit `data/bds/<build>` by hand.
- A hotfix of the build a data version was imported from (same protocol, newer) is checked against that build by `update`
  itself and only recorded in `builds.json` when it sends the same data; when it differs, it is kept as a gap.
- Hotfix builds between two `update` builds: `builds list --from <build>`, then `builds check --from <build> --limit 1`. A
  kept build with data its data version lacks is a gap and needs a data version of its own (an `import`).
- Manual after an import: the state order of new blocks, re-importing a protocol whose network data changed in a hotfix, a
  codec (section e).
- Compare the compiled palette with a CloudburstMC/Data checkout (cb/data keeps one version at HEAD; check out the wanted
  commit; the one pinned in `recapture.yml` is `0021592b1a4253528bad1e1d8b537e306e097557`, 26.60):

  ```
  git clone --filter=blob:none --no-checkout https://github.com/CloudburstMC/Data.git cb-data
  git -C cb-data checkout 0021592b1a4253528bad1e1d8b537e306e097557
  ./gradlew :tools:run --args="dev export --data-version 26.60 --out build/export-26.60"
  ./gradlew :tools:run --args="verify cloudburst --source cb-data --data-version 26.60 --against build/export-26.60 --report build/verify-26.60.md"
  ```

  `CloudburstDataTest` does both steps for every bundled release against the files committed in
  `tools/src/test/resources/test-data/<version>/` (commits in its `SOURCE.md`). A mismatch is a finding about the data,
  not a test to loosen: unresolved ones are listed in the test (`KNOWN_FINDINGS`).

## b. A full recapture (add-on or capture code changed)

After a change to the model, fixtures, `bds-feedback.json` or the add-on generator, every kept build is captured again
([Full recapture](data-pipeline.md#full-recapture)).

- CI: the `recapture` label (someone with write access) on the pull request that changes the add-on, or Actions >
  Recapture > Run workflow with `ref` = the branch. Rehearsal: `builds: 1.26.63.1` and `dry-run`.
- Merge order: the recapture PR into its branch first (for a data update `bds-data/<channel>`), then that branch into
  `main`.
- If `assemble` exits with 3 because inference changed an add-on input (artifact `recapture-guard-diff`), commit that
  change and run again until a pass changes nothing.
- Local equivalent: `ci recapture plan --output plan.json`, `update --capture-only` per leg, `ci recapture assemble`,
  `./gradlew :paletter:classes :paletter-recipes:classes`. `./gradlew :tools:generateAddon` rebuilds the add-on.

## c. A new data version line (e.g. 26.80)

1. `versions.txt` is generated (`<data version> <first protocol> [preview] [codec=...]`). `update --channel
   release|preview` imports a new protocol and writes the line; `--data-version <x.y>` overrides the name.
2. The first protocol is that of the first build that spoke it. If that was a preview, it keeps the preview protocol until
   `builds check`/`update` verify a build; `builds table` flags a data version whose first protocol no verified build has.
3. Only the newest preview is bundled. Importing a newer preview or its release drops the old one and its
   `data/bds/<build>` captures. `PinnedProbes` are pinned to a data version, so the release of a preview captures them
   again on import; before a newer preview drops one whose release was never imported, pin the dropped version's probes
   (`permutation-tags`) to the new one.
4. When the preview becomes a release: `update --channel release`. `@SincePreview` marks go away on regeneration;
   `First in Bedrock` and `@BedrockSince` are derived from the captures, never typed. Commit `constants-history.json` with
   the classes.
5. Run `builds table` (or `builds check`); `checkBuilds` fails if `data/bds/builds.md` is stale.
6. Behaviour values: `checkBehaviour` fails while a bundled release has no data in `data/behaviour/captures.nbt`, and when
   a bundled palette of a version with data changed. Run `import behaviour` on the pinned checkouts, or
   `generateBehaviour` when only the palette changed; review "Version changes to check" in the report.

## d. A new or changed component

1. `generateModel` re-reads the creator docs, then `generateAddon`, `capture spec --channel release`, `inferMappings`,
   repeated until `bds-feedback.json` stops changing.
2. Fields no inferred rule explains need a hand codec: a method `name(Ops ops, C c, C.Builder b)` in
   `internal/component/HandCodecs.java`, `VisualCodecs.java` or `LookupCodecs.java`, named in `HandTransforms.java`
   (tools, `BY_PATH` and `CODECS`); its Javadoc must say why no rule fits and what evidence backs it.
3. `data/model/api.json` (hand) names the Java shape only: names, unions, value forms, open enums. A union field also needs
   a hand transform. An intended change of a field's shape (nullable to required) goes in `shapeChanges` with the
   evidence; `api-history.json` refuses it otherwise.
4. `verify mappings --strict` (`checkMappings`) fails on integer bits no field explains, unmapped wire paths and `linked`
   fields. Capture again so the generator links them; if that is done, add a rule or hand transform.
5. `generate components`; commit `data/model/api-history.json` with the sources. A `warning:` line means a component or
   field left the model and keeps a deprecated stand-in: review it. `ComponentConformanceTest` has no exceptions: close
   gaps in the model or a transform.
6. If the golden file test (synthetic variants) fails on an intended change: `./gradlew :tools:test
   -PupdateGolden=true`, review the diff. Any change that alters the add-on needs a recapture (section b).

## e. The Cloudburst protocol needs a new codec

A build with a protocol newer than the newest codec is captured with the newest one (recorded as `codec=`). To get its
own codec, bump `protocol` in `gradle/libs.versions.toml` to a build that has it (a timestamped snapshot, in sync with
Geyser) and run `update` again. The codec itself is added in CloudburstMC/Protocol.

## f. Releasing

See [releasing.md](releasing.md).

## g. Troubleshooting `update`

| Message or symptom | Meaning |
|---|---|
| "captures of different platforms are not compared" | The committed captures are another platform than your BDS. Use Windows. |
| `--against checks release builds only`, `--capture-only ... not data/bds, not with --verify-only` | Option misuse; give a directory of its own. |
| `No kept build in data/bds to compare` | `--against` names a build with no captures. |
| `BDS answers neither a RakNet ping nor NetherNet LAN discovery with a protocol` | BDS did not start or speaks neither; read `<cache>/runs/<platform>-<version>/` logs. |
| `No experiments for the capture: no committed experiments.json at or below ...` | No earlier toggle record; pass `--experiments a,b` (to `update` or `capture spec`), or `--experiments=` for none. |
| `BDS's documentation generator wrote no docs (see bds-docgen.log)` | The schema and potion step failed. |
| "The add-on's script did not register all its components" | The spec add-on's script failed in BDS; see the content log. |
| "linked", "residual bits", "unclassified wire paths" | `verify mappings --strict`; section d, step 4. |
| Spec captures differ between builds | Different add-ons; recapture (section b). |
| a `check*` task is stale | Run the matching `generate` (`import voxel-shapes` for shapes) or `builds table`; commit. `checkBlocks` also fails on a version file that still has its block states: `generateBlocks` moves them into the definitions. |
| `checkBlocks`: a palette is not a cartesian product, has no unique property order or is out of name hash order | A version file was imported (`import --source`) whose palette the generated definitions cannot say. Never edit the generated classes: extend `BlockDefinitions` (and `BlockModel`, `BlockDiff`, `BlockCode` in the tools) with a test in `BlockCodeTest`. |
| "The block states the library derives for ... are not the ones its data file was written with" | Definitions and version file are of different palettes (a hand edit, a merge of two data changes, a file of another library). Take both from one commit, or import the version again. |
| The generated block classes do not compile after a change of `BlockDefinitions` | They are the only copy of the palettes. Before changing `BlockDefinitions`, run `dev blocks-export --out <dir>`. To recover: `git checkout <last green commit> -- paletter/src/generated/java/dev/opencollab/paletter/internal/vanilla/blocks`, or copy the exported files into `paletter/src/main/resources/paletter`, delete the package and run `generateBlocks`. |
| `generateBehaviour` does not start: the generated behaviour classes do not compile | Delete `paletter/src/generated/java/dev/opencollab/paletter/internal/behaviour/vanilla` and run `generateBehaviour` again (the library compiles without it). |
| Exit code 1 from Gradle on a run with decisions | Gradle maps every non-zero code to 1. Use `./gradlew :tools:installDist` and `tools/build/install/tools/bin/tools update ...` (2 = decisions open). |

## h. Retiring a protocol

When Paletter stops bundling a data version:

1. `retire <window protocol>` (the `windowProtocol` of its captures in `data/model/mappings.json`) drops that protocol's
   captures, removes it from every window of `mappings.json` and `mappings-evidence.json` (an empty window goes), and
   joins neighbouring windows whose wire shape is now the same.
2. It prints what else belongs to the protocol: the `versions.txt` row and bundled data (`<version>.nbt`, the recipes
   bundle), its `data/bds/<build>` directories, its CloudburstMC/Data test data and `SOURCE.md` row, its block id order
   file. Delete or edit those by hand. A build directory can hold one-off evidence that tests pin: the probes of
   `PinnedProbes` (for `26.60`, captured on `1.26.63.1`: `creative-large`, `creative-probe-file-order`, `override`) and its
   `behaviour-probe` (`BlockHashesTest`, `CreativeOrderCheckTest`, `FixedAddonsTest`, `AbsentComponentTest`,
   `ItemOverrideTest`). Keep them, or pin the probes to another data version (with their tests) and recapture first.
3. Then `builds table`, `inferMappings` (must change nothing), `generateComponentApi`, `generateConstants`,
   `generateBehaviour` and `generateBlocks`, each in its own Gradle run; the build must be green. `generateBlocks` and
   `generateBehaviour` make the next version the base with what it inherited folded in (`retire` marked the version
   retired in `captures.nbt`; its captures stay because newer versions inherit them). The report lists the version until
   the next `import behaviour`. A component no remaining window has leaves `mappings.json`; its API keeps a stand-in.

## Pins

Every version, commit or credential bumped by hand.

| Pin | Where | When and how to bump |
|---|---|---|
| Cloudburst protocol snapshot (`protocol`) | `gradle/libs.versions.toml` | A BDS protocol without its own codec (section e). Follow Geyser; then `update` again. |
| CloudburstMC/Network snapshot (`network`, NetherNet) | `gradle/libs.versions.toml` | With Geyser, or when the capture client cannot reach a new BDS over NetherNet. |
| libdatachannel snapshot (`libdatachannel`) | `gradle/libs.versions.toml` | With `network`. |
| MicrosoftDocs/minecraft-creator commit (`DocsFetcher.PINNED_COMMIT`) | `tools/.../model/docs/DocsFetcher.java` | When the docs document new components: set `PINNED_COMMIT` (`regenerate.yml` runs `docs` on it and commits `components.json`), review `data/model`, recapture (section b). |
| CloudburstMC/Data commit | `data/behaviour/sources.json` | When they have dumps of a newer version: move the pin, run `import behaviour` on checkouts at them, commit `captures.nbt`, the generated behaviour classes and `REPORT.md`; review the `SOURCE ONLY` changes. |
| Test data of `CloudburstDataTest` | `tools/src/test/resources/test-data/` and its `SOURCE.md` | With the pin above, and when a version's bundled data is refreshed from another BDS build: `git show <commit>:<file>` from a CloudburstMC/Data clone into the version's folder, update its row. |
| Format version of the add-ons (`formatVersion`) | `data/model/fixtures.json` | When BDS retires the format: change it, recapture (section b). |
| Recipe unlock formats (`UnlockProbe.FORMATS`) | `tools/.../capture/addon/UnlockProbe.java` | Add the formats a new build's `behavior_packs/**/recipes` use (copied from the 1.26.63.1 vanilla packs). |
| Engine versions of the extra spec packs (`AddonWriter.ENGINE_VERSIONS`) | `tools/.../capture/addon/AddonWriter.java` | When BDS refuses a `min_engine_version`: drop it, recapture. |
| `@minecraft/server` of the Script API dump add-on | `data/addons/dump/manifest.json` | When BDS no longer ships `2.4.0`: set a stable version the build's `script-modules.json` lists. |
| Script module of the script custom components (`scriptComponents.module`) | `data/model/fixtures.json` | Like the dump add-on's. |
| Windows runner image (`windows-2025`) | `bds-data.yml`, `recapture.yml` | When GitHub retires the image: bump both, then run `bds-data.yml` with `verify-only` on the newest kept build; any difference is the image's. |
| GitHub Actions and Gradle dependencies | `.github/workflows/*.yml`, `gradle/libs.versions.toml` | Dependabot weekly; the Cloudburst and opencollab snapshots are left out. |

Moves by itself: `Capture.NEWEST`, the newest build of each channel, the release build list (Bedrock-OSS/BDS-Versions,
recorded in `data/bds/builds.json`), zip checksums of kept builds, and the wiki pages the hand-run key probe (`KeyDiscovery`) reads
(the moving `wiki` branch of Bedrock-OSS/bedrock-wiki).
