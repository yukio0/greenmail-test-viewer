# Changelog

The notable changes in each version of GreenMail Test Viewer.

## Unreleased

### Extension

- Records the emails that a `@BeforeEach` method deletes from GreenMail, for example with
  `purgeEmailFromAllMailboxes()`, also when `GreenMailExtension` starts GreenMail for each test.
  Before, these emails were lost.
- The link logged for a failed test opens the run in which the test failed, also after the tests
  ran again, in a viewer of this version or later. Before, it opened the latest result of the
  test, which could be from a later run where the test passed.
- An email received outside tests, for example in `@AfterAll`, while a test of another class used
  the same GreenMail instance, lists the class among its possible tests. Before, it listed only the
  other test, even when it was the only one, as if that test had sent it.

### Viewer

- Shows the emails of a test about a second after the test ends, rather than up to five seconds
  later: it checks the records twice a second, and the page asks for changes every second.
- While the records change, the email that is shown is no longer read again each time, which took
  long for a large one, unless its file was replaced. Only the result of its test and its run are
  checked.
- While the records change, the buttons and **More details** of the email that is shown, and the
  **Show more** button of the list, keep the focus, and a download of the `.eml` that fails
  meanwhile still tells why. Before, the focus was lost each time a test of the same run sent an
  email or the result of the test changed.
- The edges that resize the panes tell screen readers the current width or height of their pane.
  Before, they told it only after it was changed with them, and no longer after a double-click.
- Shows a class among the possible tests of an `(Ambiguous)` email as `(Outside tests)`, such as
  `(Outside tests) · OrderTest`, when the extension of this version or later recorded it so.
- Does not follow links or junctions inside a directory with records, so that a link put there
  cannot make the viewer read a file elsewhere and serve it, for example as a raw `.eml` download.
- Shows, and searches, every text of a `multipart/mixed` email in its text body, such as a footer
  added after the text, rather than only the first. A blank text or HTML part no longer hides the
  body after it.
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
