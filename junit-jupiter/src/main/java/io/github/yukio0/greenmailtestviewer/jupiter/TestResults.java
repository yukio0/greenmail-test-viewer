package io.github.yukio0.greenmailtestviewer.jupiter;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.util.function.Supplier;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.opentest4j.TestAbortedException;

/**
 * Writes the results of the tests of the classes that use GreenMail. The results of a class are
 * held back until GreenMail is found in it.
 */
final class TestResults {

  private static final Logger LOGGER =
      System.getLogger(GreenMailTestViewerExtension.class.getName());

  private TestResults() {}

  static String resultOf(Throwable failure) {
    if (failure == null) {
      return "passed";
    }
    return failure instanceof TestAbortedException ? "aborted" : "failed";
  }

  static void write(ExtensionContext context, String result, Throwable error) {
    write(context, () -> MailOwner.test(context), result, error);
  }

  static void write(
      ExtensionContext context, Supplier<MailOwner> test, String result, Throwable error) {
    Recording.record(
        context,
        () -> {
          ExtensionContext classContext = Contexts.classContext(context);
          for (ClassState state : Contexts.classStates(classContext)) {
            state.testReported();
          }
          ReportedResult reported = new ReportedResult(context, test.get(), result, error);
          if (!usesGreenMail(classContext)) {
            Contexts.classState(classContext).keepResult(reported);
            return;
          }
          writeKept(classContext);
          write(reported);
        });
  }

  /** Writes the results that were held back until GreenMail was found in the class. */
  static void writeKept(ExtensionContext classContext) {
    for (ReportedResult kept : Contexts.classState(classContext).takeKeptResults()) {
      Recording.record(kept.context, () -> write(kept));
    }
  }

  /**
   * Whether GreenMail was found in the fields of the class, mails were collected for it, or it is
   * annotated and an instance was registered with {@link GreenMailTestViewerExtension#watch}.
   * Results of other classes are not written, so that enabling the extension for every class does
   * not fill the viewer.
   */
  static boolean usesGreenMail(ExtensionContext classContext) {
    ClassState state = Contexts.classState(classContext);
    return !state.isEmpty()
        || state.hasMails()
        || (GreenMailFinder.isWatching()
            && Contexts.isAnnotated(classContext.getRequiredTestClass()));
  }

  private static void write(ReportedResult reported) throws IOException {
    ExtensionContext context = reported.context;
    RunWriter writer = Recording.writer(context);
    writer.writeTestResult(reported.test, reported.result, reported.error);
    if ("failed".equals(reported.result)) {
      logViewerLink(context, writer.runDirectory().getFileName().toString());
    }
  }

  private static void logViewerLink(ExtensionContext context, String runName) {
    ViewerLink.forTest(
            context.getConfigurationParameter(ViewerLink.CONFIGURATION_PARAMETER),
            context.getUniqueId(),
            runName)
        .ifPresent(link ->
            LOGGER.log(
                Level.INFO,
                "{0} failed. See its emails in GreenMail Test Viewer: {1}",
                context.getDisplayName(),
                link));
  }
}
