package io.github.yukio0.greenmailtestviewer.jupiter.samples;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.ServerSetupTest;
import io.github.yukio0.greenmailtestviewer.jupiter.GreenMailTestViewer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * No test runs, and GreenMail is stopped, which drops its mails, before the extension's afterAll.
 */
@GreenMailTestViewer
public class AllDisabledPerClassSample {

  @RegisterExtension
  static final GreenMailExtension greenMail =
      new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort()).withPerMethodLifecycle(false);

  @BeforeAll
  static void sendSetupMail() {
    Mails.send(greenMail, "before all without tests");
  }

  @Test
  @Disabled("for the sample")
  void disabled() {}
}
