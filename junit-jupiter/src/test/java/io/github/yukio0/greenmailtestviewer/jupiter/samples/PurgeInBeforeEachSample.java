package io.github.yukio0.greenmailtestviewer.jupiter.samples;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.store.FolderException;
import com.icegreen.greenmail.util.ServerSetupTest;
import io.github.yukio0.greenmailtestviewer.jupiter.GreenMailTestViewer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** GreenMail starts after the extension's beforeEach, and the mail is deleted before the test. */
@GreenMailTestViewer
public class PurgeInBeforeEachSample {

  @RegisterExtension
  final GreenMailExtension greenMail = new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort());

  @BeforeEach
  void receivesAndPurges() throws FolderException {
    Mails.send(greenMail, "purged in before each");
    greenMail.purgeEmailFromAllMailboxes();
  }

  @Test
  void sendsAfterThePurge() {
    Mails.send(greenMail, "sent by the test");
  }
}
