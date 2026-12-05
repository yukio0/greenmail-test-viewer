package io.github.yukio0.greenmailtestviewer.viewer;

import static com.microsoft.playwright.assertions.PlaywrightAssertions.assertThat;

import com.microsoft.playwright.Locator;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.options.AriaRole;
import com.microsoft.playwright.options.SelectOption;
import io.github.yukio0.greenmailtestviewer.viewer.RecordFiles.RunFiles;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;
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

  private void welcomeRun(String name, String hour, String code) {
    String time = "2026-11-01T" + hour + ":00";
    RunFiles run = output.run(name, time + ":00.000Z");
    String mail =
        String.join(
            "\r\n",
            "From: sender@example.com",
            "To: receiver@example.com",
            "Subject: Welcome aboard",
            "Date: Sun, 1 Nov 2026 " + hour + ":00:01 +0000",
            "Message-ID: <" + hour + "@example.com>",
            "MIME-Version: 1.0",
            "Content-Type: text/plain; charset=UTF-8",
            "",
            "Hello Taro,",
            "Your code is " + code + ".",
            "See you soon.",
            "");
    run.testMail(SIGNUP, "sendsWelcome", mail.getBytes(StandardCharsets.UTF_8), time + ":01.000Z");
    run.test(SIGNUP, "sendsWelcome", "passed", time + ":02.000Z");
    run.finish(time + ":03.000Z");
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
