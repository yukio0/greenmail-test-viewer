package io.github.yukio0.greenmailtestviewer.viewer;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

class StaticFilesTest {

  private static final Pattern IMPORT = Pattern.compile("from \"(\\./[^\"]+)\"");
  // Files next to the page. The link to "/" is the page itself.
  private static final Pattern INDEX_LINK =
      Pattern.compile("(?:src|href)=\"(?!#|/\"|[a-z]+:)([^\"]+)\"");
  // In double quotes, single quotes or none, as CSS allows.
  private static final Pattern CSS_URL =
      Pattern.compile(
          "url\\(\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\"'()\\s]*))\\s*\\)", Pattern.CASE_INSENSITIVE);
  // A URL with a scheme, such as data:, or a reference within the page.
  private static final Pattern NOT_A_FILE =
      Pattern.compile("[a-z][a-z0-9+.-]*:|#", Pattern.CASE_INSENSITIVE);

  @Test
  void containsOnlyAsciiSoThatTheScreenIsInEnglish() throws Exception {
    for (Path file : files()) {
      String content = Files.readString(file, StandardCharsets.UTF_8);
      for (int i = 0; i < content.length(); i++) {
        assertThat((int) content.charAt(i))
            .as("character %d of %s", i, file.getFileName())
            .isLessThan(0x80);
      }
    }
  }

  @Test
  void neverParsesStringsAsHtml() throws Exception {
    for (Path file : javaScriptFiles()) {
      String content = Files.readString(file, StandardCharsets.UTF_8);
      assertThat(content)
          .as(file.getFileName().toString())
          .doesNotContain(".innerHTML")
          .doesNotContain(".outerHTML")
          .doesNotContain("insertAdjacentHTML")
          .doesNotContain("document.write")
          .doesNotContain("eval(")
          .doesNotContain("new Function");
    }
  }

  @Test
  void importsOnlyFilesThatExist() throws Exception {
    for (Path file : javaScriptFiles()) {
      Matcher matcher = IMPORT.matcher(Files.readString(file, StandardCharsets.UTF_8));
      while (matcher.find()) {
        assertThat(file.resolveSibling(matcher.group(1)))
            .as("import in %s", file.getFileName())
            .isRegularFile();
      }
    }
    String index = Files.readString(directory().resolve("index.html"), StandardCharsets.UTF_8);
    assertThat(index).contains("src=\"js/main.js\"", "href=\"styles.css\"", "href=\"favicon.svg\"");
    Matcher link = INDEX_LINK.matcher(index);
    while (link.find()) {
      assertThat(directory().resolve(link.group(1))).as("link in index.html").isRegularFile();
    }
    String styles = Files.readString(directory().resolve("styles.css"), StandardCharsets.UTF_8);
    assertThat(filesOfUrls(styles)).contains("attachment.svg");
    for (String file : filesOfUrls(styles)) {
      assertThat(directory().resolve(file)).as("url in styles.css").isRegularFile();
    }
  }

  @Test
  void findsTheFilesOfTheUrlsOfAStyleSheetInEachFormThatCssAllows() {
    assertThat(
            filesOfUrls(
                ".a { mask: url(\"a.svg\") } .b { mask: URL( 'b c.svg' ) } .c { mask: url(c.svg) }"
                    + " .d { background: url(data:image/png;base64,AAAA), url(#e),"
                    + " url(\"https://example.test/f.svg\") }"))
        .containsExactly("a.svg", "b c.svg", "c.svg");
  }

  /** The files that the url() of a style sheet point to, next to the style sheet. */
  private static List<String> filesOfUrls(String css) {
    List<String> files = new ArrayList<>();
    Matcher url = CSS_URL.matcher(css);
    while (url.find()) {
      String target =
          Stream.of(url.group(1), url.group(2), url.group(3))
              .filter(Objects::nonNull)
              .findFirst()
              .orElseThrow();
      if (!NOT_A_FILE.matcher(target).lookingAt()) {
        files.add(target);
      }
    }
    return files;
  }

  @Test
  void theIconsAreSvgImages() throws Exception {
    assertThat(svg("favicon.svg").getAttribute("viewBox")).isEqualTo("0 0 32 32");
    assertThat(svg("attachment.svg").getAttribute("viewBox")).isEqualTo("0 0 16 16");
  }

  private static Element svg(String name) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setNamespaceAware(true);
    Element root =
        factory.newDocumentBuilder().parse(directory().resolve(name).toFile()).getDocumentElement();
    assertThat(root.getNamespaceURI()).as(name).isEqualTo("http://www.w3.org/2000/svg");
    assertThat(root.getLocalName()).as(name).isEqualTo("svg");
    return root;
  }

  private static List<Path> javaScriptFiles() throws Exception {
    return files().stream()
        .filter(file -> file.toString().endsWith(".js"))
        .collect(Collectors.toList());
  }

  private static List<Path> files() throws Exception {
    List<Path> files = new ArrayList<>();
    try (Stream<Path> paths = Files.walk(directory())) {
      paths.filter(Files::isRegularFile).forEach(files::add);
    }
    assertThat(files).isNotEmpty();
    return files;
  }

  private static Path directory() throws URISyntaxException, IOException {
    return Path.of(StaticFilesTest.class.getResource("/static/index.html").toURI()).getParent();
  }
}
