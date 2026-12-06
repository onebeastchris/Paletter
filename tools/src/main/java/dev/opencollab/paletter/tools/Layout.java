package dev.opencollab.paletter.tools;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Stream;

/** Where the repository keeps its non-code inputs, relative to its root. See docs/data-pipeline.md. */
public final class Layout {
    /** The component model and the generators' inputs: components.json, mappings.json, ... */
    public static final String MODEL = "data/model";
    /** One directory per BDS version: captures, Script API dump, experiment record, report. */
    public static final String BDS = "data/bds";
    /** The add-on packs the tooling runs on BDS. */
    public static final String ADDONS = "data/addons";
    public static final String DUMP_ADDON = ADDONS + "/dump";
    public static final String CREATIVE_ADDON = ADDONS + "/creative";
    public static final String PROBE_ADDON = ADDONS + "/probe";
    public static final String BEHAVIOUR_DUMP_ADDON = ADDONS + "/behaviour-dump";
    /** Places every block state next to the capture client, which records the sequential id of each ({@code PaletteIds}). */
    public static final String PALETTE_PROBE_ADDON = ADDONS + "/palette-probe";
    /** Hand-written probe add-ons ({@code PinnedProbes}), each with a README of what it showed. */
    public static final String OVERRIDE_ADDON = ADDONS + "/override";
    public static final String PERMUTATION_TAGS_ADDON = ADDONS + "/permutation-tags";

    private Layout() {
    }

    /** The newest {@code file} in {@code data/bds} of a build older than {@code version}, or null. */
    public static Path previousBuildWith(Path bds, String version, String file) throws IOException {
        if (!Files.isDirectory(bds)) {
            return null;
        }
        Path result = null;
        try (Stream<Path> builds = Files.list(bds)) {
            for (Path build : builds.sorted((a, b) -> Versions.compare(a.getFileName().toString(), b.getFileName().toString())).toList()) {
                if (Versions.compare(build.getFileName().toString(), version) < 0 && Files.isRegularFile(build.resolve(file))) {
                    result = build.resolve(file);
                }
            }
        }
        return result;
    }
}
