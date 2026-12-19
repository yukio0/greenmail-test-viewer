package io.github.yukio0.greenmailtestviewer.viewer;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Route;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.SelectOption;
import io.github.yukio0.greenmailtestviewer.viewer.RecordFiles.RunFiles;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

class DiffScreenTest extends ScreenTestBase {

  @Test
  void showsWhatChangedSinceTheEarlierRun() {
    welcomeRun("run1", "10", "1234");
    welcomeRun("run2", "11", "5678");
    output
        .run("run3", "2026-11-01T12:00:00.000Z")
        .outsideClassMail("Nightly report", "2026-11-01T12:00:01.000Z");
    open();

    card("Nightly report").click();
    assertThat(tab("Diff")).hasClass(Pattern.compile("no-content"));
    card("Welcome aboard").click();
    assertThat(tab("Diff")).not().hasClass(Pattern.compile("no-content"));
    tab("Diff").click();

    assertThat(tabPanel()).containsText("Differences in Text.");
    assertThat(section("Text")).hasAttribute("open", "");
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1234");
    assertThat(section("Text").locator(".diff-line.added mark")).hasText("5678");
    assertThat(section("Summary")).not().hasAttribute("open", "");
    assertThat(section("Summary")).containsText("No changes");
    assertThat(section("Headers")).containsText("No changes");
    assertThat(runSelect().locator("optgroup")).hasAttribute("label", "Earlier runs");
    // The test sent one email, so there is no other to choose.
    assertThat(messageSelect()).hasCount(0);
    assertThat(page).hasURL(Pattern.compile("compare="));

    page.getByLabel("Ignore headers that change every time").uncheck();
    assertThat(section("Headers")).containsText("+2");
    assertThat(section("Headers").locator(".diff-line.added"))
        .containsText(
            new String[] {"Date: Sun, 1 Nov 2026 11:00:01 +0000", "Message-ID: <11@example.com>"});

    tab("Text").click();
    assertThat(page).not().hasURL(Pattern.compile("compare="));
  }

  @Test
  void anotherRunCanBeChosenAndTheChoiceIsKeptOnReload() {
    welcomeRun("run1", "10", "1111");
    welcomeRun("run2", "11", "2222");
    welcomeRun("run3", "12", "3333");
    open();
    card("Welcome aboard").click();
    tab("Diff").click();
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("2222");

    runSelect().focus();
    runSelect().selectOption(new SelectOption().setIndex(1));
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    assertThat(runSelect()).isFocused();

    page.reload();
    assertThat(tab("Diff")).hasAttribute("aria-selected", "true");
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    assertThat(section("Text").locator(".diff-line.added mark")).hasText("3333");
  }

  @Test
  void suggestsTheMailWithTheSameSubjectAndAnotherCanBeChosen() {
    for (String[] run : new String[][] {{"run1", "10"}, {"run2", "11"}}) {
      RunFiles files = output.run(run[0], "2026-11-01T" + run[1] + ":00:00.000Z");
      files.testMail(SIGNUP, "sendsCodes", "Code 1", "2026-11-01T" + run[1] + ":00:01.000Z");
      files.testMail(SIGNUP, "sendsCodes", "Code 2", "2026-11-01T" + run[1] + ":00:02.000Z");
      files.test(SIGNUP, "sendsCodes", "passed", "2026-11-01T" + run[1] + ":00:03.000Z");
      files.finish("2026-11-01T" + run[1] + ":00:04.000Z");
    }
    open();
    card("Code 2").click();
    tab("Diff").click();

    assertThat(messageSelect().locator("option"))
        .hasText(
            new String[] {"1. Code 1 → receiver@example.com", "2. Code 2 → receiver@example.com"});
    assertThat(tabPanel()).containsText("No differences");

    messageSelect().selectOption(new SelectOption().setIndex(0));
    assertThat(section("Summary").locator(".diff-line.removed")).containsText("Subject: Code 1");
    assertThat(section("Summary").locator(".diff-line.added")).containsText("Subject: Code 2");
  }

  @Test
  void aNewRunIsAddedToTheRunsToCompareWith() {
    welcomeRun("run1", "10", "1111");
    welcomeRun("run2", "11", "2222");
    open();
    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    card("Welcome aboard").click();
    tab("Diff").click();
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");

    welcomeRun("run3", "12", "3333");
    readRecordsAgain();

    assertThat(runSelect().locator("optgroup")).hasCount(2);
    assertThat(runSelect().locator("optgroup").nth(1)).hasAttribute("label", "Later runs");
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
  }

  @Test
  void showsWhoTheMailWasDeliveredTo() {
    // A Bcc address is not in the headers of the mail that GreenMail receives.
    welcomeRun("run1", "10", "1111");
    RunFiles second = output.run("run2", "2026-11-01T11:00:00.000Z");
    second.testMail(
        SIGNUP,
        "sendsWelcome",
        welcomeMail("11", "1111"),
        "2026-11-01T11:00:01.000Z",
        List.of("audit@example.com", "receiver@example.com"));
    second.test(SIGNUP, "sendsWelcome", "passed", "2026-11-01T11:00:02.000Z");
    second.finish("2026-11-01T11:00:03.000Z");
    open();
    card("Welcome aboard").click();
    tab("Diff").click();

    assertThat(section("Summary")).hasAttribute("open", "");
    assertThat(section("Summary").locator(".diff-line.removed"))
        .hasText(Pattern.compile("Delivered to: receiver@example\\.com$"));
    assertThat(section("Summary").locator(".diff-line.added"))
        .hasText(Pattern.compile("Delivered to: audit@example\\.com, receiver@example\\.com$"));
  }

  @Test
  void theMailComparedWithIsLoadedAgainWhenItsFileWasReplaced() throws IOException {
    RunFiles first = welcomeRun("run1", "10", "1111");
    welcomeRun("run2", "11", "2222");
    open();
    card("Welcome aboard").click();
    tab("Diff").click();
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");

    Files.write(first.directory().resolve("messages/000001.eml"), welcomeMail("10", "11112"));
    output
        .run("run3", "2026-11-01T12:00:00.000Z")
        .outsideClassMail("Nightly report", "2026-11-01T12:00:01.000Z");
    readRecordsAgain();

    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("11112");
    assertThat(section("Text").locator(".diff-line.added mark")).hasText("2222");
  }

  @Test
  void theMailComparedWithIsLoadedAgainWhenTheRecordsChangeAfterItWasNotFound() {
    welcomeRun("run1", "10", "1111");
    welcomeRun("run2", "11", "2222");
    open();
    card("Welcome aboard").click();
    assertThat(detailHeading()).hasText("Welcome aboard");
    // The file of the mail compared with is missing for a moment, as while it is replaced.
    Pattern mail = Pattern.compile("/api/messages/[^/?]+$");
    boolean[] missing = {false};
    page.route(
        url -> mail.matcher(url).find(),
        route -> {
          if (missing[0]) {
            route.resume();
          } else {
            missing[0] = true;
            route.fulfill(
                new Route.FulfillOptions()
                    .setStatus(404)
                    .setContentType("application/json")
                    .setBody("{\"error\": \"This message is no longer available.\"}"));
          }
        });
    tab("Diff").click();
    assertThat(tabPanel()).containsText("The message to compare with is no longer available.");

    output
        .run("run3", "2026-11-01T12:00:00.000Z")
        .outsideClassMail("Nightly report", "2026-11-01T12:00:01.000Z");
    readRecordsAgain();

    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    assertThat(section("Text").locator(".diff-line.added mark")).hasText("2222");
    forgetFailedRequests();
  }

  @Test
  void aRunAddedWhileAnotherTabIsShownIsComparedWithWhenTheTabIsShownAgain() {
    welcomeRun("run1", "10", "1111");
    open();
    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    card("Welcome aboard").click();
    tab("Diff").click();
    assertThat(tabPanel()).containsText("No other run to compare with");
    tab("Text").click();

    welcomeRun("run2", "11", "2222");
    readRecordsAgain();
    // The tabs show that the records were checked.
    assertThat(tab("Diff")).not().hasClass(Pattern.compile("no-content"));
    tab("Diff").click();

    assertThat(runSelect().locator("optgroup")).hasAttribute("label", "Later runs");
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("2222");
    assertThat(section("Text").locator(".diff-line.added mark")).hasText("1111");
  }

  @Test
  void theLinesShownTheSectionsOpenedAndTheFocusStayWhenTheTabIsDrawnAgain() {
    longWelcomeRun("run1", "10", "1111");
    longWelcomeRun("run2", "11", "2222");
    open();
    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    card("Welcome aboard").click();
    tab("Diff").click();
    Locator text = section("Text");
    text.getByRole(
            AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Show 7 unchanged lines"))
        .click();
    Locator firstLine = text.locator(".diff-line").first();
    assertThat(firstLine).containsText("Line 1");
    assertThat(firstLine).isFocused();

    // A new run is drawn in the list of runs.
    longWelcomeRun("run3", "12", "3333");
    readRecordsAgain();
    assertThat(runSelect().locator("optgroup").nth(1)).hasAttribute("label", "Later runs");

    assertThat(firstLine).containsText("Line 1");
    assertThat(firstLine).isFocused();
    assertThat(text.locator(".diff-skipped")).hasText(new String[] {"Show 2 unchanged lines"});

    section("Summary").locator("summary").click();
    assertThat(section("Summary")).hasAttribute("open", "");
    page.getByLabel("Ignore headers that change every time").uncheck();
    assertThat(section("Headers")).containsText("+2");
    assertThat(section("Summary")).hasAttribute("open", "");
    assertThat(firstLine).containsText("Line 1");
  }

  @Test
  void goingBackShowsTheComparisonInTheUrlWhenTheMailLeftIsAnsweredLate() {
    for (String[] run :
        new String[][] {{"run1", "10", "1111"}, {"run2", "11", "2222"}, {"run3", "12", "3333"}}) {
      String time = "2026-11-01T" + run[1] + ":00";
      RunFiles files = output.run(run[0], time + ":00.000Z");
      files.testMail(SIGNUP, "sendsWelcome", welcomeMail(run[1], run[2]), time + ":01.000Z");
      files.test(SIGNUP, "sendsWelcome", "passed", time + ":02.000Z");
      files.testMail(SIGNUP, "sendsReminder", "Friendly reminder", time + ":03.000Z");
      files.test(SIGNUP, "sendsReminder", "passed", time + ":04.000Z");
      files.finish(time + ":05.000Z");
    }
    open();
    card("Welcome aboard").click();
    tab("Diff").click();
    runSelect().selectOption(new SelectOption().setIndex(1));
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    assertThat(page).hasURL(Pattern.compile("compare="));
    String welcome = hashParam("message");
    String compared = hashParam("compare");

    // Back is pressed while the reminder waits for the mails to compare it with, and they arrive
    // while the welcome mail is loaded.
    List<Route> waiting = new ArrayList<>();
    AtomicReference<Predicate<String>> held =
        new AtomicReference<>(url -> url.endsWith("/counterparts"));
    page.route(
        "**/api/messages/**",
        route -> {
          if (held.get().test(route.request().url())) {
            waiting.add(route);
          } else {
            route.resume();
          }
        });
    card("Friendly reminder").click();
    page.waitForCondition(() -> waiting.size() == 1);
    held.set(url -> url.endsWith("/api/messages/" + welcome));
    page.goBack();
    page.waitForCondition(() -> waiting.size() == 2);
    held.set(url -> false);
    page.waitForResponse(
        response -> response.url().endsWith("/counterparts"), waiting.get(0)::resume);
    // Lets the page read the answer for the reminder.
    page.evaluate("() => new Promise((resolve) => setTimeout(resolve, 100))");
    waiting.get(1).resume();

    assertThat(tab("Diff")).hasAttribute("aria-selected", "true");
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    assertThat(section("Text").locator(".diff-line.added mark")).hasText("3333");
    Assertions.assertThat(hashParam("compare")).isEqualTo(compared);
  }

  @Test
  void goingBackToAComparisonOfTheMailShownOpensTheDiffTab() {
    welcomeRun("run1", "10", "1111");
    welcomeRun("run2", "11", "2222");
    welcomeRun("run3", "12", "3333");
    open();
    card("Welcome aboard").click();
    tab("Diff").click();
    runSelect().selectOption(new SelectOption().setIndex(1));
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    String compared = hashParam("compare");
    // The tree adds a page to the history that keeps the mail, and the Text tab takes the
    // comparison out of its URL.
    select("SignupTest");
    assertThat(listTitle()).hasText("SignupTest");
    tab("Text").click();
    assertThat(page).not().hasURL(Pattern.compile("compare="));

    page.goBack();

    assertThat(listTitle()).hasText("All messages");
    assertThat(tab("Diff")).hasAttribute("aria-selected", "true");
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    Assertions.assertThat(hashParam("compare")).isEqualTo(compared);
  }

  @Test
  void aNewRunIsAddedWhenAnotherIsChosenWhileTheRunsAreAskedFor() {
    welcomeRun("run1", "10", "1111");
    welcomeRun("run2", "11", "2222");
    welcomeRun("run3", "12", "3333");
    open();
    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    card("Welcome aboard").click();
    tab("Diff").click();
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("2222");

    // run1 is chosen while the mails to compare with, which run4 adds to, are on their way.
    List<Route> waiting = new ArrayList<>();
    boolean[] hold = {true};
    page.route(
        "**/counterparts",
        route -> {
          if (hold[0]) {
            waiting.add(route);
          } else {
            route.resume();
          }
        });
    welcomeRun("run4", "13", "4444");
    readRecordsAgain();
    page.waitForCondition(() -> !waiting.isEmpty());
    runSelect().selectOption(new SelectOption().setIndex(1));
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    hold[0] = false;
    waiting.get(0).resume();

    assertThat(runSelect().locator("optgroup").nth(1)).hasAttribute("label", "Later runs");
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
  }

  @Test
  void theRunsAreAskedForAgainWhenTheyCouldNotBeUpdated() {
    welcomeRun("run1", "10", "1111");
    welcomeRun("run2", "11", "2222");
    open();
    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    card("Welcome aboard").click();
    tab("Diff").click();
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");

    // The first request for the mails to compare with, which run3 adds to, fails.
    int[] asked = {0};
    page.route(
        "**/counterparts",
        route -> {
          if (asked[0]++ == 0) {
            route.abort();
          } else {
            route.resume();
          }
        });
    welcomeRun("run3", "12", "3333");
    readRecordsAgain();

    assertThat(runSelect().locator("optgroup").nth(1)).hasAttribute("label", "Later runs");
    assertThat(section("Text").locator(".diff-line.removed mark")).hasText("1111");
    Assertions.assertThat(asked[0]).isEqualTo(2);
    forgetFailedRequests();
  }

  @Test
  void theHiddenWordsOfALongDiffScrollWithItsLines() {
    List<String> before = new ArrayList<>();
    List<String> after = new ArrayList<>();
    for (int i = 1; i <= 100; i++) {
      before.add("Old line " + i);
      after.add("New line " + i);
    }
    welcomeRun("run1", "10", welcomeMail("10", before));
    welcomeRun("run2", "11", welcomeMail("11", after));
    open();
    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    card("Welcome aboard").click();
    tab("Diff").click();
    Locator lastWords = section("Text").locator(".diff-line.added .visually-hidden").last();
    assertThat(lastWords).hasText("Added: ");

    // As a screen reader or find in page does.
    lastWords.evaluate("words => words.scrollIntoView()");

    Assertions.assertThat(page.locator(".message-detail-pane").evaluate("pane => pane.scrollTop"))
        .isEqualTo(0);
    assertThat(tab("Diff")).isInViewport();
    assertThat(section("Text").locator(".diff-line.added").last()).isInViewport();
  }

  @Test
  void manyUnchangedLinesAreShownAtOnceWhereCallsTakeFewArguments() {
    welcomeRun("run1", "10", welcomeMail("10", manyLinesThenCode("1111")));
    welcomeRun("run2", "11", welcomeMail("11", manyLinesThenCode("2222")));
    open();
    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    card("Welcome aboard").click();
    tab("Diff").click();
    // JavaScriptCore takes at most 65,536 arguments in a call. This takes fewer, like the lines
    // here.
    page.evaluate(
        "() => {"
            + "  const replaceWith = Element.prototype.replaceWith;"
            + "  Element.prototype.replaceWith = function (...nodes) {"
            + "    if (nodes.length > 100) {"
            + "      throw new RangeError('Too many arguments');"
            + "    }"
            + "    return replaceWith.apply(this, nodes);"
            + "  };"
            + "}");

    Locator text = section("Text");
    text.getByRole(
            AriaRole.BUTTON, new Locator.GetByRoleOptions().setName("Show 197 unchanged lines"))
        .click();

    assertThat(text.locator(".diff-skipped")).hasCount(0);
    assertThat(text.locator(".diff-line")).hasCount(202);
    assertThat(text.locator(".diff-line").first()).containsText("Line 1");
    assertThat(text.locator(".diff-line").first()).isFocused();
  }

  @Test
  void namesEveryHeaderThatItLeavesOut() {
    welcomeRun("run1", "10", resentWelcomeMail("10"));
    welcomeRun("run2", "11", resentWelcomeMail("11"));
    open();
    page.locator("#run-select").selectOption(new SelectOption().setIndex(1));
    card("Welcome aboard").click();
    tab("Diff").click();

    String ignored =
        "Date, Message-ID, Received, Resent-Date, Resent-Message-ID and MIME boundaries";
    assertThat(tabPanel()).containsText("No differences, leaving out " + ignored + ".");
    assertThat(page.locator(".diff-option"))
        .hasAttribute("title", "Leaves out " + ignored + ", which differ in every message.");
    page.getByLabel("Ignore headers that change every time").uncheck();
    assertThat(section("Headers")).containsText("+4");
  }

  @Test
  void showsAnAttachmentThatChangedByOneByteOrOnlyInItsContent() {
    String kilobyte = "x".repeat(1024);
    welcomeRun("run1", "10", reportMail("10", kilobyte));
    welcomeRun("run2", "11", reportMail("11", kilobyte + "1"));
    welcomeRun("run3", "12", reportMail("12", kilobyte + "2"));
    open();
    card("Monthly report").click();
    tab("Diff").click();

    // Compared with run2, where the attachment has the same size and another content.
    assertThat(tabPanel()).containsText("Differences in Attachments.");
    assertThat(section("Attachments").locator(".diff-line.removed"))
        .hasText(
            Pattern.compile("report\\.csv · text/csv · 1,025 bytes · SHA-256 0de68f59a580f892$"));
    assertThat(section("Attachments").locator(".diff-line.added"))
        .hasText(
            Pattern.compile("report\\.csv · text/csv · 1,025 bytes · SHA-256 60e72b6e649e9d14$"));

    // One byte smaller in run1. The Attachments tab shows both sizes as 1.0 KB.
    runSelect().selectOption(new SelectOption().setIndex(1));
    assertThat(section("Attachments").locator(".diff-line.removed"))
        .hasText(
            Pattern.compile("report\\.csv · text/csv · 1,024 bytes · SHA-256 49abd65bbf7f7e40$"));
  }

  @Test
  void showsAnInlineImageThatTheHtmlNoLongerFinds() {
    welcomeRun("run1", "10", logoMail("10", "logo@example.com"));
    // Another Content-ID, which the HTML does not use.
    welcomeRun("run2", "11", logoMail("11", "logo-2@example.com"));
    open();
    card("Logo").click();
    tab("Diff").click();

    assertThat(section("Attachments")).hasAttribute("open", "");
    assertThat(section("Attachments").locator(".diff-line.removed"))
        .hasText(Pattern.compile("HTML inline images: 1 resolved, 0 missing, 0 not shown$"));
    assertThat(section("Attachments").locator(".diff-line.added"))
        .hasText(Pattern.compile("HTML inline images: 0 resolved, 1 missing, 0 not shown$"));
    // The HTML preview of the mail cannot load the missing image.
    forgetErrors("cid:logo@example.com");
  }

  @Test
  void showsWhenOnlyTheLineBreaksBetweenTagsDiffer() {
    String first = "<a href=\"https://example.com/a\">A</a>";
    String second = "<a href=\"https://example.com/b\">B</a>";
    welcomeRun("run1", "10", linksMail("10", first + second));
    // Shown as a space between the links.
    welcomeRun("run2", "11", linksMail("11", first + "\r\n" + second));
    open();
    card("Links").click();
    tab("Diff").click();

    assertThat(tabPanel()).containsText("Differences in HTML Source.");
    assertThat(section("HTML Source")).hasAttribute("open", "");
    assertThat(section("HTML Source").locator(".diff-count")).hasText("Line breaks only");
    assertThat(section("HTML Source").locator(".diff-note"))
        .containsText("Only the line breaks between tags differ");
  }

  private static byte[] linksMail(String hour, String html) {
    return String.join(
            "\r\n",
            "From: sender@example.com",
            "To: receiver@example.com",
            "Subject: Links",
            "Date: Sun, 1 Nov 2026 " + hour + ":00:01 +0000",
            "Message-ID: <" + hour + "@example.com>",
            "MIME-Version: 1.0",
            "Content-Type: text/html; charset=UTF-8",
            "",
            html,
            "")
        .getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] logoMail(String hour, String contentId) {
    return String.join(
            "\r\n",
            "From: sender@example.com",
            "To: receiver@example.com",
            "Subject: Logo",
            "Date: Sun, 1 Nov 2026 " + hour + ":00:01 +0000",
            "Message-ID: <" + hour + "@example.com>",
            "MIME-Version: 1.0",
            "Content-Type: multipart/related; boundary=\"part\"",
            "",
            "--part",
            "Content-Type: text/html; charset=UTF-8",
            "",
            "<p>Hello</p><img src=\"cid:logo@example.com\" alt=\"Logo\">",
            "--part",
            "Content-Type: image/png; name=\"logo.png\"",
            "Content-Disposition: inline; filename=\"logo.png\"",
            "Content-ID: <" + contentId + ">",
            "Content-Transfer-Encoding: base64",
            "",
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNkYAAAAAYAAjCB0C8AAAAA",
            "--part--",
            "")
        .getBytes(StandardCharsets.UTF_8);
  }

  private static byte[] reportMail(String hour, String report) {
    return String.join(
            "\r\n",
            "From: sender@example.com",
            "To: receiver@example.com",
            "Subject: Monthly report",
            "Date: Sun, 1 Nov 2026 " + hour + ":00:01 +0000",
            "Message-ID: <" + hour + "@example.com>",
            "MIME-Version: 1.0",
            "Content-Type: multipart/mixed; boundary=\"part\"",
            "",
            "--part",
            "Content-Type: text/plain; charset=UTF-8",
            "",
            "The report is attached.",
            "--part",
            "Content-Type: text/csv; name=\"report.csv\"",
            "Content-Disposition: attachment; filename=\"report.csv\"",
            "Content-Transfer-Encoding: base64",
            "",
            Base64.getMimeEncoder().encodeToString(report.getBytes(StandardCharsets.US_ASCII)),
            "--part--",
            "")
        .getBytes(StandardCharsets.UTF_8);
  }

  // Sent again, at a time and with an ID that differ in every run, as well as the welcome mail's.
  private static byte[] resentWelcomeMail(String hour) {
    String resent =
        "Resent-Date: Sun, 1 Nov 2026 "
            + hour
            + ":30:00 +0000\r\n"
            + "Resent-Message-ID: <resent-"
            + hour
            + "@example.com>\r\n";
    return (resent + new String(welcomeMail(hour, "1234"), StandardCharsets.UTF_8))
        .getBytes(StandardCharsets.UTF_8);
  }

  // 200 unchanged lines, and then the changed line.
  private static List<String> manyLinesThenCode(String code) {
    List<String> lines = new ArrayList<>();
    for (int i = 1; i <= 200; i++) {
      lines.add("Line " + i);
    }
    lines.add("Your code is " + code + ".");
    return lines;
  }

  private String hashParam(String name) {
    String hash = URI.create(page.url()).getRawFragment();
    for (String param : hash.split("&")) {
      if (param.startsWith(name + "=")) {
        return URLDecoder.decode(param.substring(name.length() + 1), StandardCharsets.UTF_8);
      }
    }
    throw new AssertionError("No " + name + " in " + page.url());
  }

  // The changed line has 10 unchanged lines before it and 5 after it.
  private void longWelcomeRun(String name, String hour, String code) {
    List<String> lines = new ArrayList<>();
    for (int i = 1; i <= 10; i++) {
      lines.add("Line " + i);
    }
    lines.add("Your code is " + code + ".");
    for (int i = 11; i <= 15; i++) {
      lines.add("Line " + i);
    }
    welcomeRun(name, hour, welcomeMail(hour, lines));
  }

  private RunFiles welcomeRun(String name, String hour, String code) {
    return welcomeRun(name, hour, welcomeMail(hour, code));
  }

  private RunFiles welcomeRun(String name, String hour, byte[] mail) {
    String time = "2026-11-01T" + hour + ":00";
    RunFiles run = output.run(name, time + ":00.000Z");
    run.testMail(SIGNUP, "sendsWelcome", mail, time + ":01.000Z");
    run.test(SIGNUP, "sendsWelcome", "passed", time + ":02.000Z");
    return run.finish(time + ":03.000Z");
  }

  private static byte[] welcomeMail(String hour, String code) {
    return welcomeMail(hour, List.of("Hello Taro,", "Your code is " + code + ".", "See you soon."));
  }

  private static byte[] welcomeMail(String hour, List<String> body) {
    List<String> lines =
        new ArrayList<>(
            List.of(
                "From: sender@example.com",
                "To: receiver@example.com",
                "Subject: Welcome aboard",
                "Date: Sun, 1 Nov 2026 " + hour + ":00:01 +0000",
                "Message-ID: <" + hour + "@example.com>",
                "MIME-Version: 1.0",
                "Content-Type: text/plain; charset=UTF-8",
                ""));
    lines.addAll(body);
    lines.add("");
    return String.join("\r\n", lines).getBytes(StandardCharsets.UTF_8);
  }

  private Locator section(String title) {
    return tabPanel()
        .locator("details.diff-section")
        .filter(
            new Locator.FilterOptions()
                .setHas(
                    page.locator(
                        ".diff-section-title",
                        new Page.LocatorOptions().setHasText(Pattern.compile("^" + title + "$")))));
  }

  private Locator runSelect() {
    return list("Compare with");
  }

  // The detail pane is named Message too.
  private Locator messageSelect() {
    return list("Message");
  }

  private Locator list(String name) {
    return page.getByRole(
        AriaRole.COMBOBOX, new Page.GetByRoleOptions().setName(name).setExact(true));
  }
}
