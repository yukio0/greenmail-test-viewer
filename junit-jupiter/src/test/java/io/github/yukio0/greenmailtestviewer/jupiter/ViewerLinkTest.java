package io.github.yukio0.greenmailtestviewer.jupiter;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class ViewerLinkTest {

  private static final String TEST = "[engine:junit-jupiter]/[class:a.B]/[method:c(int, int)]";
  private static final String ENCODED =
      "%5Bengine%3Ajunit-jupiter%5D%2F%5Bclass%3Aa.B%5D%2F%5Bmethod%3Ac%28int%2C+int%29%5D";
  private static final String RUN = "20261101-100000-1234-0a1b2c3d";

  @Test
  void pointsToTheViewerAtItsDefaultAddress() {
    assertThat(ViewerLink.forTest(Optional.empty(), TEST, RUN))
        .hasValue("http://127.0.0.1:3080/#test=" + ENCODED + "&runName=" + RUN);
  }

  @Test
  void pointsToTheConfiguredViewer() {
    assertThat(ViewerLink.forTest(Optional.of(" https://viewer.example.test/mails// "), TEST, RUN))
        .hasValue("https://viewer.example.test/mails/#test=" + ENCODED + "&runName=" + RUN);
  }

  @Test
  void isLeftOutWhenTurnedOff() {
    assertThat(ViewerLink.forTest(Optional.of("NONE"), TEST, RUN)).isEmpty();
    assertThat(ViewerLink.forTest(Optional.of(" "), TEST, RUN)).isEmpty();
    assertThat(ViewerLink.forTest(Optional.of("　"), TEST, RUN)).isEmpty();
    assertThat(ViewerLink.forTest(Optional.of("none　"), TEST, RUN)).isEmpty();
  }
}
