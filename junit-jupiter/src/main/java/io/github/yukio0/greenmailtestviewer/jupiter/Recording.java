package io.github.yukio0.greenmailtestviewer.jupiter;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Path;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Runs the steps that record mails and results, and finds the writer of their run. */
final class Recording {

  private static final Logger LOGGER =
      System.getLogger(GreenMailTestViewerExtension.class.getName());

  private Recording() {}

  /**
   * Runs a recording step. Failures are logged and never make the test fail. A LinkageError also
   * stops recording for the rest of the execution.
   */
  static void record(ExtensionContext context, Step step) {
    JUnitExecution execution = Contexts.execution(context);
    if (execution.isRecordingStopped()) {
      return;
    }
    try {
      step.run();
    } catch (IOException | RuntimeException e) {
      LOGGER.log(
          Level.WARNING,
          "Could not record the emails from GreenMail for " + context.getUniqueId(),
          e);
    } catch (LinkageError e) {
      if (execution.stopRecording()) {
        LOGGER.log(
            Level.WARNING,
            "Stopped recording the emails from GreenMail in this JUnit execution: a class or method"
                + " that the extension uses is missing or has changed, probably because this"
                + " version of GreenMail or JUnit is not supported. The tests run as usual.",
            e);
      }
    }
  }

  /** The writer of the run in the configured output directory. */
  static RunWriter writer(ExtensionContext context) throws IOException {
    Path outputDirectory =
        OutputDirectory.resolve(
            context.getConfigurationParameter(OutputDirectory.CONFIGURATION_PARAMETER),
            Path.of("").toAbsolutePath());
    int keepRuns =
        OldRuns.keepRuns(
            context.getConfigurationParameter(OldRuns.KEEP_RUNS_PARAMETER).orElse(null));
    return Contexts.execution(context).writer(outputDirectory, keepRuns);
  }

  @FunctionalInterface
  interface Step {
    void run() throws IOException;
  }
}
