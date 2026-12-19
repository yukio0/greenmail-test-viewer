# Changelog

The notable changes in each version of GreenMail Test Viewer.

## Unreleased

### Extension

- Supports GreenMail 2.0.x, which uses Jakarta Mail 2.0. Before, only GreenMail 2.1.x was
  supported.
- Supports GreenMail 1.6.x (1.6.4 or later), which uses javax.mail. The extension still needs
  Java 11 or later.

## 0.2.0 - 2026-12-19

### Extension

- Records the emails that a `@BeforeAll` or `@BeforeEach` method deletes from GreenMail, for
  example with `purgeEmailFromAllMailboxes()`, also when `GreenMailExtension` starts GreenMail.
  Before, these emails were lost.
- Records the emails that a `@BeforeAll` method receives also when no test of the class runs, such
  as when all of them are disabled, and GreenMail is stopped after the class. Before, these emails
  were lost.
- Records the emails of a GreenMail user that is deleted during a test, for example with
  `deleteUser()`, like the other deleted emails. Before, these emails were lost.
- The link logged for a failed test opens the run in which the test failed, also after the tests
  ran again, in a viewer of this version or later. Before, it opened the latest result of the
  test, which could be from a later run where the test passed.
- An email received outside tests, for example in `@AfterAll`, while a test of another class used
  the same GreenMail instance, lists the class among its possible senders. Before, it listed only
  the other test, even when it was the only one, as if that test had sent it.
- Still deletes the old runs when it cannot check whether one of them has finished, such as a run
  of another user, which it keeps and names in a warning. Before, it deleted no old run then.
- Leaves out the spaces around the values of the settings, also full-width ones, such as those
  that `junit-platform.properties` keeps at the end of a line. Before, `output-dir` kept the
  spaces at its end, and the other settings kept full-width spaces.
- Records the emails also when a copy of the extension that another class loader loaded in the
  same JVM holds the lock of the runs. Before, it recorded nothing then.
- With GreenMail 2.1.18 or later, which still delivers an email to the other recipients when one
  of them fails, records the email once with all the recipients that got it, also when the
  records are collected during its delivery. Before, the copies delivered after the failure could
  be recorded as another email.

### Viewer

- Shows the emails of a test about a second after the test ends, rather than up to five seconds
  later: it checks the records twice a second, and the page asks for changes every second.
- Finds a new output directory, such as that of a module whose tests ran for the first time,
  within about five seconds, or longer in a large project where the search takes long, rather than
  up to 30 seconds. The search no longer holds up the checks of the records.
- While the records change, the email that is shown is no longer read again each time, which took
  long for a large one, unless its file was replaced. Only the result of its test and its run are
  checked.
- Shows the new content of an email in the list and the search when its file is replaced. Before,
  they kept what was read the first time.
- When only an attachment is gone, because the file of its email was replaced, its download and
  preview tell that the attachment is no longer available, rather than the email.
- While the records change, the buttons and **More details** of the email that is shown, the
  tests listed for a class that is shown, and the **Show more** button of the list keep the focus,
  also when the file of the email was replaced, and a download of the `.eml` that fails meanwhile
  still tells why. Before, the focus was lost each time a test of the same run sent an email or the
  result of the test changed.
- **Copy** keeps the focus when it copies without the clipboard API, as when the viewer is opened
  by a host name, **Download** while the file downloads, and **Failed only** when it can no longer
  be pressed. When the button of the new emails goes while it has the focus, the focus moves to the
  order button. Before, the focus was lost. **Copied** shows for two seconds after each press of
  **Copy**, also when it is pressed again.
- The edges that resize the panes tell screen readers the current width or height of their pane,
  and the largest that the layout leaves for it. Before, they told the size only after it was
  changed with them, and no longer after a double-click, and as the largest a fixed size.
- Screen readers name the buttons that set the size of the HTML preview **Preview size**.
- The read problems panel closes with its last problem. Before, it opened again by itself with the
  next problem.
- Calls the candidates of an `(Ambiguous)` email **Possible senders** rather than **Possible
  tests**, as a class can be among them. Such a class is shown as `(Outside tests)`, such as
  `(Outside tests) · OrderTest`, when the extension of this version or later recorded it so.
- **Failed only** leaves out the `(Outside tests)` emails of a class unless its setup or teardown
  failed, as only then they may tell why. Before, it showed them for each class with a failed test.
- A `@TestFactory` method that failed is no longer shown as failed in the latest results once its
  dynamic tests ran in a later run. Before, its failure stayed the latest result.
- A past run whose class setup failed shows, and counts as failed, only the tests of the class
  known by then. Before, it also showed the tests added in later runs.
- Does not follow links or junctions inside a directory with records, so that a link put there
  cannot make the viewer read a file elsewhere and serve it, for example as a raw `.eml` download.
- Removes the SVG animations in the HTML of an email that could change its links or what it loads
  after the viewer made it safe. An SVG link whose address is only in `xlink:href` opens in a new
  tab and is listed in the **Links** tab, like the other links.
- **Resolved inline images** counts each image once, however many times the HTML uses it.
- Shows, and searches, every text of a `multipart/mixed` email in its text body, such as a footer
  added after the text, also when the text is in another format, such as Markdown, rather than only
  one of them. A blank text or HTML part no longer hides the body after it.
- Shows the body of an email rather than that of an email forwarded in it, also when the forwarded
  email comes first. The HTML or text of the forwarded email is shown only when the email has none
  of its own.
- Reads a text body of another type without a charset, such as `text/markdown`, as UTF-8, like a
  plain text body. Before, its characters other than ASCII were garbled.
- The search finds a text written with a letter and a combining mark, as macOS writes some file
  names, also when searched with the single character, and the other way around.
- No longer makes a link of a scheme that ends a sentence of a text body, as in "Addresses start
  with https://.".
- Makes a link of every address in the text body. The **Links** tab counts all the links and tells
  when it lists only the first 200. Before, the addresses after the first 200 links were not
  links, and the tab counted at most 200.
- Downloaded attachments named like the console (`CONIN$`, `CONOUT$`) or like a port with a
  superscript digit, such as `COM¹`, also get a `_` in front, as Windows reserves these names too.
- When its port is taken, the viewer suggests a `viewer-url` for the address that it is to listen
  on, and writes an IPv6 address in brackets. Before, it always suggested `127.0.0.1`.
- The **Diff** tab compares an email with the email that the same test sent in another kept run:
  the earlier run by default, or one chosen from a list. It shows what changed in the subject and
  addresses, the text body, the HTML source, the attachments (by their exact size and the SHA-256
  of their content) and the headers, and marks the words that changed in each line. Headers that
  differ in every email, such as `Date` and `Message-ID`, are left out unless you choose to see
  them. Emails sent outside the tests of a class are compared with those of the same class.

## 0.1.1 - 2026-12-04

### Extension

- Records the emails that are deleted from GreenMail during a test, for example by
  `purgeEmailFromAllMailboxes()` or by the code under test reading them over POP3 or IMAP. Before,
  only the emails still in GreenMail at the end of the test were recorded.
- After recording stopped during a test, a later JUnit execution in the same JVM no longer
  records the emails of the same GreenMail instance as `(Ambiguous)`.
- Fixed a garbled word in the message logged when an old run directory is kept because it contains
  other files.

### Viewer

- Downloaded attachments and `.eml` files whose names start with a name that Windows reserves and
  have several extensions, such as `NUL.tar.gz`, get a `_` in front, like `NUL.txt` already did.
- Choosing a run that does not have the selected test or class shows all messages, instead of an
  empty list under the old selection. A link whose selection no longer exists also no longer keeps
  it in the address.

### Gradle plugin

- Declares that it supports the configuration cache and Isolated Projects, which the Gradle Plugin
  Portal shows.

## 0.1.0 - 2026-11-23

The first release.

| What | Where | Name |
| --- | --- | --- |
| JUnit Jupiter extension | Maven Central | `io.github.yukio0:greenmail-test-viewer-junit-jupiter` |
| Viewer | Maven Central | `io.github.yukio0:greenmail-test-viewer` |
| Viewer with all its dependencies | GitHub Releases | `greenmail-test-viewer.jar` |
| Gradle plugin that starts the viewer | Gradle Plugin Portal | `io.github.yukio0.greenmail-test-viewer` |

### Extension

- `@GreenMailTestViewer` records the emails that GreenMail receives in each test, with the test
  class and method that sent them.
- Finds GreenMail instances in the fields of the test class: `GreenMailExtension`, a `GreenMail`
  that the test class starts, or a Spring bean. Other instances can be registered with
  `GreenMailTestViewerExtension.watch`.
- Ties emails to tests in `@Nested` classes, `@ParameterizedTest`, `@RepeatedTest`,
  `@ParameterizedClass` and the dynamic tests of `@TestFactory`. Emails sent outside tests, such as
  in `@BeforeAll`, are recorded separately.
- Records emails received over SMTP and SMTPS.
- Logs a link to the emails of each failed test in the viewer.
- Never makes a test fail: problems while recording are logged as warnings.
- Settings: `greenmail.testviewer.output-dir`, `greenmail.testviewer.keep-runs`,
  `greenmail.testviewer.viewer-url`, and `@GreenMailTestViewer(asyncWaitMillis = ...)` for emails
  sent asynchronously.

### Viewer

- Shows the records of all modules below the directory where it starts, in a browser: a tree of
  test classes and methods with their results, the emails of the selected item, and the selected
  email.
- Shows the latest result of each test, or a single run. **Failed only** shows only the failed
  tests, and **Search** searches subjects, addresses, bodies and test names.
- Shows an email as an HTML preview at desktop, tablet or mobile width, in a frame that runs no
  scripts, and as its HTML source, text, headers, raw message and links, with its attachments. The
  email can be downloaded as an `.eml` file.
- Checks for new records every few seconds.
- Options: `--dir`, `--host`, `--port`, `--allowed-host`, `--open` and
  `--block-remote-css-and-fonts`.

### Gradle plugin

- Adds the `greenmailTestViewer` task, which starts the viewer of the same version, fetched from
  the repositories of the build.

### Requirements

- Java 11 or later
- GreenMail 2.1.x (2.1.0 or later)
- JUnit 5.6 or later
- Gradle 8.0 or later for the Gradle plugin, and Maven 3.6.3 or later for starting the viewer with
  exec-maven-plugin
