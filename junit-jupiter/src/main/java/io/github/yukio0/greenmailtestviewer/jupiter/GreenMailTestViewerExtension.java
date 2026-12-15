package io.github.yukio0.greenmailtestviewer.jupiter;

import com.icegreen.greenmail.base.GreenMailOperations;
import io.github.yukio0.greenmailtestviewer.jupiter.GreenMailFinder.FoundGreenMail;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.AfterTestExecutionCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.BeforeTestExecutionCallback;
import org.junit.jupiter.api.extension.DynamicTestInvocationContext;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.InvocationInterceptor;
import org.junit.jupiter.api.extension.LifecycleMethodExecutionExceptionHandler;
import org.junit.jupiter.api.extension.ReflectiveInvocationContext;
import org.junit.jupiter.api.extension.TestWatcher;
import org.junit.platform.commons.support.AnnotationSupport;

/**
 * JUnit Jupiter extension that records the emails GreenMail receives, with the test that was
 * running when they arrived. Use it through {@link GreenMailTestViewer}.
 *
 * <p>It does not start or stop GreenMail. It collects the new emails at points of the test
 * lifecycle, such as right after each test method and each {@code @AfterEach} method, before other
 * extensions stop GreenMail. Emails that a test deletes from GreenMail before then are still
 * collected. Recording never makes a test fail: problems are logged.
 */
public final class GreenMailTestViewerExtension
    implements BeforeAllCallback,
        BeforeEachCallback,
        BeforeTestExecutionCallback,
        AfterTestExecutionCallback,
        AfterEachCallback,
        AfterAllCallback,
        TestWatcher,
        LifecycleMethodExecutionExceptionHandler,
        InvocationInterceptor {

  private static final Logger LOGGER =
      System.getLogger(GreenMailTestViewerExtension.class.getName());

  /** Creates the extension. JUnit calls this; register the extension with the annotation. */
  public GreenMailTestViewerExtension() {}

  /**
   * Registers a GreenMail instance that is not held in a field of the test class. It is used by all
   * test classes with the extension. The extension holds only a weak reference to it, so
   * registering it does not prevent garbage collection.
   *
   * @param greenMail the GreenMail whose emails are recorded
   */
  public static void watch(GreenMailOperations greenMail) {
    GreenMailFinder.watch(Objects.requireNonNull(greenMail, "greenMail"));
  }

  @Override
  public void beforeAll(ExtensionContext context) {
    Contexts.execution(context);
    Recording.record(
        context,
        () -> {
          List<GreenMailOperations> greenMails = classGreenMails(context);
          MailOwner owner =
              Contexts.enclosingClassContext(context)
                  .map(MailOwner::outsideTest)
                  .orElse(MailOwner.outsideClass());
          collect(context, greenMails, owner);
          MailOwnership.startRecording(greenMails);
        });
  }

  @Override
  public void interceptBeforeAllMethod(
      Invocation<Void> invocation,
      ReflectiveInvocationContext<Method> invocationContext,
      ExtensionContext extensionContext)
      throws Throwable {
    // GreenMail that other extensions start in their beforeAll, after this extension's, is found
    // only now. Recording starts before each @BeforeAll method, so that the mails it deletes are
    // recorded too.
    Recording.record(
        extensionContext, () -> MailOwnership.startRecording(classGreenMails(extensionContext)));
    try {
      invocation.proceed();
    } finally {
      // Collects before other extensions stop GreenMail in their afterAll, which discards its
      // mails. Otherwise they would be collected only before the first test, and lost when no test
      // runs, such as when all tests are disabled.
      Recording.record(extensionContext, () -> collectOutsideTests(extensionContext));
    }
  }

  @Override
  public void beforeEach(ExtensionContext context) {
    Recording.record(
        context,
        () -> {
          List<GreenMailOperations> greenMails = testGreenMails(context);
          collect(context, greenMails, MailOwner.outsideTest(Contexts.classContext(context)));
          MailOwnership.startRecording(greenMails);
          startTest(context, greenMails);
        });
  }

  @Override
  public void interceptBeforeEachMethod(
      Invocation<Void> invocation,
      ReflectiveInvocationContext<Method> invocationContext,
      ExtensionContext extensionContext)
      throws Throwable {
    // GreenMail that other extensions start in their beforeEach, after this extension's, is found
    // only now. Recording starts before each @BeforeEach method, so that the mails it deletes are
    // recorded too.
    startRecordingTest(extensionContext);
    invocation.proceed();
  }

  @Override
  public void beforeTestExecution(ExtensionContext context) {
    // GreenMail started by @BeforeEach, or by other extensions in a class without @BeforeEach, is
    // found only now. Recording starts here at the latest, so that the mails of the test method can
    // be distinguished by their SMTP transaction.
    startRecordingTest(context);
  }

  private static void startRecordingTest(ExtensionContext methodContext) {
    Recording.record(
        methodContext,
        () -> {
          List<GreenMailOperations> greenMails = testGreenMails(methodContext);
          MailOwnership.startRecording(greenMails);
          startTest(methodContext, greenMails);
        });
  }

  @Override
  public void afterTestExecution(ExtensionContext context) {
    waitForAsynchronousMails(context);
    Recording.record(context, () -> collectForTest(context));
  }

  @Override
  public void interceptAfterEachMethod(
      Invocation<Void> invocation,
      ReflectiveInvocationContext<Method> invocationContext,
      ExtensionContext extensionContext)
      throws Throwable {
    try {
      invocation.proceed();
    } finally {
      // Collects before other extensions stop GreenMail, which discards its mails.
      Recording.record(extensionContext, () -> collectForTest(extensionContext));
    }
  }

  @Override
  public void interceptDynamicTest(
      Invocation<Void> invocation,
      DynamicTestInvocationContext invocationContext,
      ExtensionContext extensionContext)
      throws Throwable {
    recordDynamicTest(invocation, extensionContext);
  }

  /**
   * Records a dynamic test with JUnit 5.6 and 5.7, which call this method rather than the one
   * above.
   *
   * @deprecated JUnit calls it, not users. It is kept for JUnit 5.6 and 5.7.
   */
  @Override
  @Deprecated
  public void interceptDynamicTest(Invocation<Void> invocation, ExtensionContext extensionContext)
      throws Throwable {
    recordDynamicTest(invocation, extensionContext);
  }

  @Override
  public void afterEach(ExtensionContext context) {
    Recording.record(
        context,
        () -> {
          List<GreenMailOperations> greenMails = testGreenMails(context);
          try {
            collect(context, greenMails, MailOwner.test(context));
          } finally {
            // Finishes the test even if a mail could not be written; a test left running would make
            // later mails ambiguous.
            finishTest(context, greenMails);
          }
        });
    // JUnit does not report a @TestFactory method to test watchers, so its own failure is recorded
    // here. Its success is not: the viewer stops showing an earlier failure once its dynamic tests
    // ran again.
    if (isTestFactory(context)) {
      context
          .getExecutionException()
          .ifPresent(failure -> TestResults.write(context, TestResults.resultOf(failure), failure));
    }
  }

  @Override
  public void interceptAfterAllMethod(
      Invocation<Void> invocation,
      ReflectiveInvocationContext<Method> invocationContext,
      ExtensionContext extensionContext)
      throws Throwable {
    try {
      invocation.proceed();
    } finally {
      Recording.record(extensionContext, () -> collectOutsideTests(extensionContext));
    }
  }

  @Override
  public void afterAll(ExtensionContext context) {
    Recording.record(context, () -> collectOutsideTests(context));
    // Recorded separately from the mails, so that a mail that cannot be written does not cause the
    // class failure to be lost.
    Recording.record(
        context,
        () -> {
          if (TestResults.usesGreenMail(context)) {
            TestResults.writeKept(context);
          }
        });
    Recording.record(
        context,
        () -> {
          ClassState state = Contexts.classState(context);
          Class<?> testClass = context.getRequiredTestClass();
          Optional<Throwable> failure = context.getExecutionException();
          if (failure.isPresent()
              && (TestResults.usesGreenMail(context) || Contexts.isAnnotated(testClass))) {
            for (Map.Entry<String, Throwable> stage : state.failures(failure.get()).entrySet()) {
              Recording.writer(context)
                  .writeClassFailure(
                      MailOwner.outsideTest(context), stage.getKey(), stage.getValue());
            }
          }
          if (state.isEmpty() && !GreenMailFinder.isWatching() && Contexts.isAnnotated(testClass)) {
            LOGGER.log(
                Level.WARNING,
                "No GreenMail instance was found in the fields of {0}. If it is held elsewhere,"
                    + " register it with GreenMailTestViewerExtension.watch(greenMail).",
                testClass.getName());
          }
        });
  }

  @Override
  public void handleBeforeAllMethodExecutionException(ExtensionContext context, Throwable throwable)
      throws Throwable {
    Recording.record(
        context,
        () -> {
          Contexts.classState(context).failedAt(ClassState.BEFORE_ALL, throwable);
          collectOutsideTests(context);
        });
    throw throwable;
  }

  @Override
  public void handleBeforeEachMethodExecutionException(
      ExtensionContext context, Throwable throwable) throws Throwable {
    // The test does not run, and other extensions may stop GreenMail before afterEach.
    Recording.record(context, () -> collectForTest(context));
    throw throwable;
  }

  @Override
  public void handleAfterEachMethodExecutionException(ExtensionContext context, Throwable throwable)
      throws Throwable {
    Recording.record(context, () -> collectForTest(context));
    throw throwable;
  }

  @Override
  public void handleAfterAllMethodExecutionException(ExtensionContext context, Throwable throwable)
      throws Throwable {
    Recording.record(
        context,
        () -> {
          Contexts.classState(context).failedAt(ClassState.AFTER_ALL, throwable);
          collectOutsideTests(context);
        });
    throw throwable;
  }

  @Override
  public void testSuccessful(ExtensionContext context) {
    TestResults.write(context, "passed", null);
  }

  @Override
  public void testFailed(ExtensionContext context, Throwable cause) {
    TestResults.write(context, "failed", cause);
  }

  @Override
  public void testAborted(ExtensionContext context, Throwable cause) {
    TestResults.write(context, "aborted", cause);
  }

  @Override
  public void testDisabled(ExtensionContext context, Optional<String> reason) {
    TestResults.write(context, "disabled", null);
  }

  private static void recordDynamicTest(
      Invocation<Void> invocation, ExtensionContext dynamicContext) throws Throwable {
    Optional<ExtensionContext> found = Contexts.methodContext(dynamicContext);
    if (!found.isPresent()) {
      invocation.proceed();
      return;
    }
    ExtensionContext factoryContext = found.get();
    MailOwner test = MailOwner.dynamicTest(dynamicContext, factoryContext);
    Recording.record(
        dynamicContext,
        () -> {
          List<GreenMailOperations> greenMails = testGreenMails(factoryContext);
          collect(factoryContext, greenMails, MailOwner.test(factoryContext));
          MailOwnership.startRecording(greenMails);
          startTest(dynamicContext, greenMails, test);
        });
    Throwable failure = null;
    try {
      invocation.proceed();
    } catch (Throwable t) {
      failure = t;
      throw t;
    } finally {
      waitForAsynchronousMails(factoryContext);
      Recording.record(
          dynamicContext,
          () -> {
            List<GreenMailOperations> greenMails = testGreenMails(factoryContext);
            try {
              collect(dynamicContext, greenMails, test);
            } finally {
              finishTest(dynamicContext, greenMails);
            }
          });
      TestResults.write(dynamicContext, () -> test, TestResults.resultOf(failure), failure);
    }
  }

  private static boolean isTestFactory(ExtensionContext context) {
    return context
        .getTestMethod()
        .map(method -> AnnotationSupport.isAnnotated(method, TestFactory.class))
        .orElse(false);
  }

  private static List<GreenMailOperations> classGreenMails(ExtensionContext classContext) {
    addFound(classContext, GreenMailFinder.findInFields(classContext));
    return GreenMailFinder.withWatched(Contexts.classState(classContext).greenMails());
  }

  private static List<GreenMailOperations> testGreenMails(ExtensionContext methodContext) {
    List<FoundGreenMail> found = GreenMailFinder.findInFields(methodContext);
    addFound(methodContext, found);
    return GreenMailFinder.withWatched(Contexts.testState(methodContext).add(found));
  }

  private static void collectForTest(ExtensionContext methodContext) throws IOException {
    collect(methodContext, testGreenMails(methodContext), MailOwner.test(methodContext));
  }

  private static void collectOutsideTests(ExtensionContext classContext) throws IOException {
    collect(classContext, classGreenMails(classContext), MailOwner.outsideTest(classContext));
  }

  /**
   * Writes the new mails of the given GreenMail instances. A mail of a GreenMail that other tests
   * use at the same time is recorded as ambiguous. The run directory is created on the first mail.
   */
  private static void collect(
      ExtensionContext context, List<GreenMailOperations> greenMails, MailOwner owner)
      throws IOException {
    RunWriter writer = null;
    String testKey = owner.phase() == MailOwner.Phase.TEST ? runningTestKey(context) : null;
    for (GreenMailOperations greenMail : greenMails) {
      MailOwnership.OwnedMails taken = MailOwnership.takeNewMails(greenMail, owner, testKey);
      if (taken == null) {
        continue;
      }
      // Written outside the lock of MailOwnership, so that tests running in parallel do not wait
      // for it.
      if (owner.phase() != MailOwner.Phase.OUTSIDE_CLASS) {
        for (ClassState state : Contexts.classStates(context)) {
          state.mailsCollected();
        }
      }
      if (writer == null) {
        writer = Recording.writer(context);
      }
      for (ReceivedMail mail : taken.mails) {
        try {
          writer.writeMail(taken.owner, mail);
        } catch (IOException | RuntimeException e) {
          LOGGER.log(
              Level.WARNING,
              "Could not record an email from GreenMail for "
                  + context.getUniqueId()
                  + ". The other emails are still recorded.",
              e);
        }
      }
    }
  }

  private static void startTest(
      ExtensionContext methodContext, List<GreenMailOperations> greenMails) {
    startTest(methodContext, greenMails, MailOwner.test(methodContext));
  }

  private static void startTest(
      ExtensionContext context, List<GreenMailOperations> greenMails, MailOwner test) {
    MailOwnership.startTest(greenMails, runningTestKey(context), test);
  }

  private static void finishTest(
      ExtensionContext methodContext, List<GreenMailOperations> greenMails) {
    MailOwnership.finishTest(greenMails, runningTestKey(methodContext));
  }

  private static String runningTestKey(ExtensionContext methodContext) {
    return Contexts.execution(methodContext).testKey(methodContext.getUniqueId());
  }

  private static void waitForAsynchronousMails(ExtensionContext context) {
    long millis =
        Contexts.findAnnotation(context.getRequiredTestClass())
            .map(GreenMailTestViewer::asyncWaitMillis)
            .orElse(0L);
    if (millis <= 0) {
      return;
    }
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  private static void addFound(ExtensionContext context, List<FoundGreenMail> found) {
    List<ClassState> states = Contexts.classStates(context);
    for (int i = 0; i < states.size(); i++) {
      states.get(i).add(found, i == 0);
    }
  }
}
