package io.github.yukio0.greenmailtestviewer.viewer;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import com.microsoft.playwright.options.SelectOption;
import io.github.yukio0.greenmailtestviewer.viewer.RecordFiles.RunFiles;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/** The link that the extension logs for a failed test, which names the run in which it failed. */
class FailureLinkScreenTest extends ScreenTestBase {

  @Test
  void opensTheRunInWhichTheTestFailedAfterTheTestsRanAgain() {
    writeRuns("failed", "passed");
    openLink("run1");

    assertThat(page.locator("#run-select")).hasValue(Pattern.compile("\\.run1$"));
    assertThat(listTitle()).hasText("sendsWelcome()");
    assertThat(treeItem("sendsWelcome()")).hasAttribute("aria-selected", "true");
    assertThat(cards()).hasCount(1);
    assertThat(cards()).containsText("Welcome, first try");
    assertThat(page).hasURL(Pattern.compile("run=[^&]*\\.run1(&|$)"));
    assertThat(page).not().hasURL(Pattern.compile("runName="));
    assertThat(page).not().hasURL(Pattern.compile("test="));
  }

  @Test
  void opensTheRunInWhichTheTestFailedWhenTheRunCouldNotBeLoadedAtFirst() {
    writeRuns("failed", "passed");
    open();
    // The tree of the run cannot be loaded once, as while the viewer restarts.
    boolean[] failed = {false};
    page.route(
        url -> url.contains("/api/tree?") && url.contains("run="),
        route -> {
          if (failed[0]) {
            route.resume();
          } else {
            failed[0] = true;
            route.abort();
          }
        });
    page.navigate(page.url() + linkFragment("run1"));

    assertThat(page.locator("#run-select")).hasValue(Pattern.compile("\\.run1$"));
    assertThat(listTitle()).hasText("sendsWelcome()");
    assertThat(cards()).hasCount(1);
    assertThat(cards()).containsText("Welcome, first try");
    assertThat(page).not().hasURL(Pattern.compile("runName="));
    forgetFailedRequests();
  }

  @Test
  void keepsTheLatestResultOfEachTestWhenTheTestFailedInTheLatestRun() {
    writeRuns("passed", "failed");
    openLink("run2");

    assertThat(listTitle()).hasText("sendsWelcome()");
    assertThat(cards()).hasCount(1);
    assertThat(cards()).containsText("Welcome, second try");
    assertThat(page.locator("#run-select")).hasValue("");
    assertThat(page).not().hasURL(Pattern.compile("run="));
    assertThat(page).not().hasURL(Pattern.compile("runName="));
  }

  @Test
  void opensTheTestInTheModuleOfTheRunWhenAnotherModuleHasTheSameTest() {
    writeRuns("passed", "failed");
    RecordFiles admin = RecordFiles.create(project.resolve("admin/build/greenmail-test-viewer"));
    RunFiles other = admin.run("run3", "2026-11-01T11:00:00.000Z");
    other.testMail(SIGNUP, "sendsWelcome", "Welcome, other module", "2026-11-01T11:00:01.000Z");
    other.test(SIGNUP, "sendsWelcome", "passed", "2026-11-01T11:00:02.000Z");
    other.finish("2026-11-01T11:00:03.000Z");
    openLink("run2");

    assertThat(listTitle()).hasText("sendsWelcome()");
    assertThat(cards()).hasCount(1);
    assertThat(cards()).containsText("Welcome, second try");
    assertThat(page.locator("#run-select")).hasValue("");
  }

  @Test
  void opensTheRunOfAFailedTestFactoryAfterItsDynamicTestsRanAgain() {
    // The latest results no longer show the factory, which ran again without a record.
    String factory = RecordFiles.classId(SIGNUP) + "/[test-factory:signups()]";
    RunFiles first = output.run("run1", "2026-11-01T09:00:00.000Z");
    first.testWithId(factory, SIGNUP, "signups", "failed", "2026-11-01T09:00:01.000Z");
    first.finish("2026-11-01T09:00:02.000Z");
    RunFiles second = output.run("run2", "2026-11-01T10:00:00.000Z");
    second.testWithId(
        factory + "/[dynamic-test:#1]",
        SIGNUP,
        "signups",
        "alice",
        "passed",
        "2026-11-01T10:00:01.000Z");
    second.finish("2026-11-01T10:00:02.000Z");
    open(
        1440, 900, "#test=" + URLEncoder.encode(factory, StandardCharsets.UTF_8) + "&runName=run1");

    assertThat(page.locator("#run-select")).hasValue(Pattern.compile("\\.run1$"));
    assertThat(listTitle()).hasText("signups()");
    assertThat(treeItem("signups()")).hasAttribute("aria-selected", "true");
    assertThat(page).not().hasURL(Pattern.compile("runName="));
    assertThat(page).not().hasURL(Pattern.compile("test="));
  }

  @Test
  void opensTheLatestResultWhenTheRunIsNoLongerKept() {
    writeRuns("failed", "passed");
    openLink("20261101-080000-1234-0a1b2c3d");

    assertThat(listTitle()).hasText("sendsWelcome()");
    assertThat(cards()).hasCount(1);
    assertThat(cards()).containsText("Welcome, second try");
    assertThat(page.locator("#run-select")).hasValue("");
    assertThat(page).not().hasURL(Pattern.compile("run="));
    assertThat(page).not().hasURL(Pattern.compile("runName="));
  }

  @Test
  void keepsARunChosenWhileTheLinkWaitsForItsTest() {
    writeRuns("failed", "passed");
    String test = RecordFiles.methodId(SIGNUP, "sendsLater");
    open(1440, 900, "#test=" + URLEncoder.encode(test, StandardCharsets.UTF_8) + "&runName=run3");
    assertThat(listTitle()).hasText("All messages");
    assertThat(page).hasURL(Pattern.compile("runName=run3"));

    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    assertThat(page).hasURL(Pattern.compile("run="));
    page.locator("#run-select").selectOption(new SelectOption().setIndex(0));
    assertThat(page).not().hasURL(Pattern.compile("run="));
    assertThat(page).hasURL(Pattern.compile("test="));
    assertThat(page).not().hasURL(Pattern.compile("runName="));
    RunFiles third = output.run("run3", "2026-11-01T11:00:00.000Z");
    third.testMail(SIGNUP, "sendsLater", "Later, third try", "2026-11-01T11:00:01.000Z");
    third.test(SIGNUP, "sendsLater", "failed", "2026-11-01T11:00:02.000Z");
    third.finish("2026-11-01T11:00:03.000Z");
    RunFiles fourth = output.run("run4", "2026-11-01T12:00:00.000Z");
    fourth.testMail(SIGNUP, "sendsLater", "Later, fourth try", "2026-11-01T12:00:01.000Z");
    fourth.test(SIGNUP, "sendsLater", "passed", "2026-11-01T12:00:02.000Z");
    fourth.finish("2026-11-01T12:00:03.000Z");
    readRecordsAgain();

    assertThat(listTitle()).hasText("sendsLater()");
    assertThat(cards()).hasCount(1);
    assertThat(cards()).containsText("Later, fourth try");
    assertThat(page.locator("#run-select")).hasValue("");
  }

  private void writeRuns(String firstResult, String secondResult) {
    RunFiles first = output.run("run1", "2026-11-01T09:00:00.000Z");
    first.testMail(SIGNUP, "sendsWelcome", "Welcome, first try", "2026-11-01T09:00:01.000Z");
    first.test(SIGNUP, "sendsWelcome", firstResult, "2026-11-01T09:00:02.000Z");
    first.testMail(INVOICE, "sendsInvoice", "Invoice 42", "2026-11-01T09:00:03.000Z");
    first.test(INVOICE, "sendsInvoice", "passed", "2026-11-01T09:00:04.000Z");
    first.finish("2026-11-01T09:00:05.000Z");
    RunFiles second = output.run("run2", "2026-11-01T10:00:00.000Z");
    second.testMail(SIGNUP, "sendsWelcome", "Welcome, second try", "2026-11-01T10:00:01.000Z");
    second.test(SIGNUP, "sendsWelcome", secondResult, "2026-11-01T10:00:02.000Z");
    second.finish("2026-11-01T10:00:03.000Z");
  }

  private void openLink(String runName) {
    open(1440, 900, linkFragment(runName));
  }

  private static String linkFragment(String runName) {
    String test = RecordFiles.methodId(SIGNUP, "sendsWelcome");
    return "#test="
        + URLEncoder.encode(test, StandardCharsets.UTF_8)
        + "&runName="
        + URLEncoder.encode(runName, StandardCharsets.UTF_8);
  }
}
