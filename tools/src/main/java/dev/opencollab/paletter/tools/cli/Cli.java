package dev.opencollab.paletter.tools.cli;

import dev.opencollab.paletter.tools.Console;
import picocli.CommandLine;
import picocli.CommandLine.Command;

/**
 * The one command line of the tooling: {@code ./gradlew :tools:run --args="<command> ..."}. Paths are relative to the
 * working directory, which is the repository root for Gradle; {@code --root} overrides it where a command reads the
 * repository. The commands are grouped like the packages, by pipeline stage (tools/README.md): {@code update} runs the
 * whole pipeline; {@code capture}, {@code model}, {@code import}, {@code generate} and {@code verify} run one step of it;
 * {@code dev} holds the inspection tools and {@code ci} what only the workflows run.
 */
@Command(name = "paletter-tools", mixinStandardHelpOptions = true, subcommands = {
    UpdateCommands.UpdateCommand.class, UpdateCommands.Builds.class, Cli.Capture.class, Cli.Model.class, Cli.Import.class,
    Cli.Generate.class, Cli.Verify.class, Cli.Dev.class, Cli.Ci.class
})
public final class Cli {
    @Command(name = "capture", description = "Runs BDS and records one capture (each is also a step of update)", subcommands = {
        UpdateCommands.SpecCaptureCommand.class, UpdateCommands.CreativeProbeCommand.class, UpdateCommands.EducationCaptureCommand.class,
        UpdateCommands.RecipesCaptureCommand.class, BdsCommands.ScriptDumpCommand.class, BdsCommands.BdsSchemaCommand.class,
        BdsCommands.BehaviourProbeCommand.class, BdsCommands.BehaviourDumpCommand.class, DataCommands.VoxelShapesCommand.CaptureShapes.class,
        CaptureCommands.CaptureCommand.class, CaptureCommands.Experiments.class, ModelCommands.Addon.class
    })
    static final class Capture {
    }

    @Command(name = "model", description = "The component model: the creator docs and what the captures say of the wire", subcommands = {
        ModelCommands.Docs.class, ModelCommands.Infer.class, ModelCommands.Retire.class
    })
    static final class Model {
    }

    @Command(name = "import", description = "Brings captures into the bundled data and the capture stores", subcommands = {
        DataCommands.Import.class, BdsCommands.BehaviourCommand.Import.class, DataCommands.VoxelShapesCommand.ImportShapes.class,
        DataCommands.RecipesImportCommand.class, DataCommands.ExperimentMarksCommand.class, DataCommands.VariantNamesCommand.class
    })
    static final class Import {
    }

    @Command(name = "generate", description = "Writes generated code from the committed data", subcommands = {
        GeneratorCommands.Constants.Generate.class, GeneratorCommands.Components.Generate.class, GeneratorCommands.Blocks.Generate.class,
        BdsCommands.BehaviourCommand.Generate.class
    })
    static final class Generate {
    }

    @Command(name = "verify", description = "Checks committed data and code (exit 1 on a difference), and compares with other sources", subcommands = {
        GeneratorCommands.Constants.Check.class, GeneratorCommands.Components.Check.class, GeneratorCommands.Blocks.Check.class,
        BdsCommands.BehaviourCommand.Check.class, DataCommands.VoxelShapesCommand.CheckShapes.class, ModelCommands.CheckMappings.class,
        DataCommands.VerifyCommand.class, DataCommands.DataDiffCommand.class, BdsCommands.BdsCompareCommand.class,
        DataCommands.RecipesDiffCommand.class, CaptureCommands.CompareCommand.class, BdsCommands.WhiteboxCommand.class,
        BdsCommands.RarityCommand.class, BdsCommands.WhiteboxCoverageCommand.class, BdsCommands.BdsInventoryCommand.class
    })
    static final class Verify {
    }

    @Command(name = "dev", description = "Inspection tools: dumps of the bundled data", subcommands = {
        GeneratorCommands.InspectCommand.class, DataCommands.ExportCommand.class, GeneratorCommands.Blocks.Export.class, DataCommands.BaselineCommand.class,
        DataCommands.CheckData.class
    })
    static final class Dev {
    }

    @Command(name = "ci", hidden = true, description = "What only the workflows run", subcommands = {
        DailyCommands.Daily.class, RecaptureCommands.Recapture.class, BdsCommands.Bds.class
    })
    static final class Ci {
    }

    public static void main(String[] args) {
        System.exit(commandLine().execute(args));
    }

    /** The command line as {@link #main} runs it. */
    static CommandLine commandLine() {
        CommandLine commandLine = new CommandLine(new Cli());
        commandLine.setCaseInsensitiveEnumValuesAllowed(true);
        // A mistake of the caller (a missing or wrong option) is a message, not a stack trace
        commandLine.setExecutionExceptionHandler((exception, command, parseResult) -> {
            if (!(exception instanceof IllegalArgumentException)) {
                throw exception;
            }
            Console.error(exception.getMessage());
            return 1;
        });
        return commandLine;
    }
}
