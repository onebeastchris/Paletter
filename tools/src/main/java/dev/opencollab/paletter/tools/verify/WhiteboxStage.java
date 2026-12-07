package dev.opencollab.paletter.tools.verify;

import dev.opencollab.paletter.tools.pipeline.UpdateContext;
import dev.opencollab.paletter.tools.acquire.BdsDistribution;
import dev.opencollab.paletter.tools.verify.whitebox.Rarity;
import dev.opencollab.paletter.tools.verify.whitebox.Whitebox;
import dev.opencollab.paletter.tools.verify.whitebox.WhiteboxAttention;
import dev.opencollab.paletter.tools.verify.whitebox.WhiteboxCoverage;
import dev.opencollab.paletter.tools.verify.whitebox.WhiteboxRun;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

/** What the code of the build's Linux binary can send, and which of it no capture shows; the item rarities of its Windows binary. */
public final class WhiteboxStage {
    private final UpdateContext ctx;

    public WhiteboxStage(UpdateContext ctx) {
        this.ctx = ctx;
    }

    /**
     * What the code of the build's Linux binary can send ({@code whitebox}) and which of it no capture shows
     * ({@code whitebox-coverage}). Advisory: nothing else of the update depends on it, so whatever goes wrong here (an
     * exception, a failed self-check) is a FAIL row and the facts are not written. New gaps are listed under "Needs attention".
     */
    public void whitebox(Path cache, BdsDistribution distribution) {
        String build = distribution.version();
        try {
            WhiteboxRun run = WhiteboxRun.of(BdsDistribution.resolve(true, ctx.preview, build).zip(cache, ctx.root), ctx.root, build);
            if (!run.problems().isEmpty()) {
                ctx.report.check(Report.Status.FAIL, "White-box", "white-box unavailable for this build: " + String.join("; ", run.problems()));
                return;
            }
            Path data = ctx.bdsData.resolve(build);
            ctx.stage(data.resolve(Whitebox.FILE), Whitebox.json(run.facts()).getBytes(StandardCharsets.UTF_8), "white-box facts " + build);
            List<String> changes = run.changes().stream().filter(line -> line.startsWith("!")).toList();
            ctx.report.check(Report.Status.INFO, "White-box", run.changes().isEmpty() ? "no changes against the build before"
                : changes.size() + " changes of what the code sends, " + (run.changes().size() - changes.size()) + " of how it writes it");
            if (!run.open().isEmpty()) {
                ctx.report.action("capture what changed in the code and no capture of this build shows", "Changes", WhiteboxAttention.table(run.open()));
            }
            List<String> rewritten = run.changes().stream().filter(line -> line.startsWith("~")).toList();
            if (!rewritten.isEmpty()) {
                ctx.report.evidence("Writers whose code changed", rewritten);
            }
            if (run.coverage() == null) {
                ctx.report.check(Report.Status.SKIP, "White-box coverage", "no captures of this build");
                return;
            }
            ctx.stage(data.resolve(WhiteboxCoverage.FILE), run.coverage().getBytes(StandardCharsets.UTF_8), "white-box coverage " + build);
            ctx.report.check(Report.Status.INFO, "White-box coverage", run.gaps().size() + " things the code can send that no capture shows, "
                + run.newGaps().size() + " new");
            if (!run.newGaps().isEmpty()) {
                ctx.report.action("capture them with a spec variant, a format sweep entry or a probe add-on", "New gaps",
                    run.newGaps().stream().map(gap -> "- " + gap.subject() + ": " + gap.missing()).toList());
            }
        } catch (Exception | StackOverflowError | OutOfMemoryError e) {
            // Also what a binary the analysis does not expect can run into: deep listings, a large image
            ctx.report.check(Report.Status.FAIL, "White-box", "white-box unavailable for this build: " + e);
        }
    }

    /**
     * The rarity of every item ({@code rarity.json}), read from the build's Windows binary with the items and blocks of its
     * Script API dump ({@link Rarity#items}). Whatever goes wrong is a FAIL row and nothing is written: the behaviour import then has no rarity of this build.
     */
    public void rarity(Path cache, BdsDistribution distribution, Set<String> items) {
        String build = distribution.version();
        try {
            JsonObject rarity = Rarity.read(BdsDistribution.resolve(false, ctx.preview, build).zip(cache, ctx.root), items, build);
            ctx.stage(ctx.bdsData.resolve(build).resolve(Rarity.FILE), Rarity.json(rarity).getBytes(StandardCharsets.UTF_8), "item rarities " + build);
            ctx.report.check(Report.Status.INFO, "Rarity", rarity.getAsJsonObject("base").size() + " items, "
                + rarity.getAsJsonArray("unknown").size() + " without a name static (unknown)");
        } catch (Exception | OutOfMemoryError e) {
            ctx.report.check(Report.Status.FAIL, "Rarity", "the rarities are unavailable for this build: " + e);
        }
    }
}
