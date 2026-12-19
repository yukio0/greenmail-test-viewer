# GreenMail Test Viewer

## JDK

- Run Gradle on JDK 21: set `JAVA_HOME` to it. Spotless formats the Java code with
  google-java-format 2.0.0, which needs Gradle to run on Java 21.
- The code is compiled with a JDK 21 toolchain for Java 11 (`--release 11`), as GreenMail 2.1 runs
  on Java 11. The compiler rejects APIs newer than Java 11. Only `examples-greenmail21` targets
  Java 17, for Spring.
- Tests run on the Java version that their module targets: Java 11, or Java 17 for
  `examples-greenmail21` and for the tests of `gradle-plugin`. `junit-jupiter` also runs its tests
  on Java 11, 17, 21 and 25 with other versions of JUnit and GreenMail. Gradle downloads the JDKs
  that are missing.
- Without JDK 21 on the machine: `docker compose run --rm dev ./gradlew build`.

## Modules

- `junit-jupiter`: the JUnit Jupiter extension, `@GreenMailTestViewer`. It records the emails that
  GreenMail receives in each test, with the test that sent them, below
  `build/greenmail-test-viewer/` of the module under test. Published to Maven Central as
  `io.github.yukio0:greenmail-test-viewer-junit-jupiter`. GreenMail and JUnit come from the user's
  test classpath (`compileOnly`). GreenMail 1.6 uses `javax.mail` in place of `jakarta.mail`, so
  the main code names no mail types: `MimeMessages` reads the mails by reflection. Its tests run
  for GreenMail 1.6 with `jakarta.mail` replaced by `javax.mail`.
- `viewer`: the viewer, a Java HTTP server (`ViewerMain`) that reads those records and shows them
  in a browser. The screen is plain HTML, CSS and JavaScript modules in
  `viewer/src/main/resources/static`, served as they are, without a build step. Published to Maven
  Central as `io.github.yukio0:greenmail-test-viewer`; `shadowJar` makes
  `greenmail-test-viewer.jar` with all dependencies for GitHub Releases. `src/test` has the unit
  and API tests, and `src/uiTest` has the UI tests in real browsers with Playwright.
- `gradle-plugin`: the Gradle plugin `io.github.yukio0.greenmail-test-viewer`. Its
  `greenmailTestViewer` task starts the viewer of the same version. Its tests run builds with the
  oldest supported Gradle (8.0) and the current one, which take the viewer from a local Maven
  repository.
- `examples-greenmail21`: example tests that use the extension with GreenMail 2.1.x, also with
  Spring. Not published. `failingExamples`, `diffExamples` and `loadExamples` write records with
  failures, changing contents or many emails, to try the viewer with.
- `examples-greenmail16` and `examples-greenmail20`: example tests with GreenMail 1.6.x, which uses
  `javax.mail`, and with GreenMail 2.0.x, which uses Jakarta Mail 2.0. Not published. They run on
  Java 11 without Spring, so that only the mail library of that GreenMail version is on their
  classpath.

## Tests

- `./gradlew build` runs the tests of all modules, with the version combinations of
  `junit-jupiter`, and checks the formatting of the Java and Gradle files. It leaves out the UI
  tests.
- UI tests: `./gradlew :viewer:uiTest` runs them in Chromium, Firefox and WebKit, and
  `./gradlew :viewer:uiTestChromium` (or `uiTestFirefox`, `uiTestWebKit`) in one browser. The first
  run downloads the browser. On Linux, `./gradlew :viewer:installPlaywrightDependencies` installs
  the system libraries that the browsers need, as root.
- One test class or method: add `--tests`, for example
  `./gradlew :viewer:uiTestChromium --tests '*LiveUpdateScreenTest'` or
  `./gradlew :viewer:test --tests '*StaticFilesTest.containsOnlyAscii*'`.
- Everything that CI runs: `./gradlew build :viewer:uiTest --continue` and
  `docker compose run --rm -T prettier --check`. It takes several minutes, so run it in the
  background.
- The results are in `*/build/test-results/` and the reports in `*/build/reports/tests/`.

## Formatting

After changing source files, format them, and keep lines within 100 columns, comments included.

- Java and Gradle files: `./gradlew spotlessApply`. Spotless uses google-java-format for Java and
  the settings in `gradle/spotless-greclipse.properties` for Gradle files. `spotlessCheck` is part
  of `./gradlew check`.
- HTML, JavaScript and CSS of the viewer (`viewer/src/main/resources/static`):
  `docker compose run --rm -T prettier`. It runs Prettier with the options in `.prettierrc.yaml`.
  `docker compose run --rm -T prettier --check` only lists the files that it would change, as CI
  does. Gradle does not format or check these files. `-T` is needed when there is no terminal.

## README

`README.md` (English) and `README-ja.md` (Japanese) have the same content. When you change one,
make the same change to the other in the same commit.
