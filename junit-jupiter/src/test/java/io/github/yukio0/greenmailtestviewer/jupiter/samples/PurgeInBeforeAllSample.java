package io.github.yukio0.greenmailtestviewer.jupiter.samples;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.store.FolderException;
import com.icegreen.greenmail.util.ServerSetupTest;
import io.github.yukio0.greenmailtestviewer.jupiter.GreenMailTestViewer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** GreenMail starts after the extension's beforeAll, and the mail is deleted in @BeforeAll. */
@GreenMailTestViewer
public class PurgeInBeforeAllSample {

  @RegisterExtension
  static final GreenMailExtension greenMail =
      new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort()).withPerMethodLifecycle(false);

  @BeforeAll
  static void receivesAndPurges() throws FolderException {
    Mails.send(greenMail, "purged in before all");
    greenMail.purgeEmailFromAllMailboxes();
  }

  @Test
  void sendsAfterThePurge() {
    Mails.send(greenMail, "sent by the test");
  }
}
