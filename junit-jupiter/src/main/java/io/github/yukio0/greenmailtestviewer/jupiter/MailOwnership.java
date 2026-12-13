package io.github.yukio0.greenmailtestviewer.jupiter;

import com.icegreen.greenmail.base.GreenMailOperations;
import java.util.List;

/**
 * Takes the new mails of GreenMail instances and decides which test they belong to, from the tests
 * that are running with each instance.
 */
final class MailOwnership {

  static final ActiveTests ACTIVE_TESTS = new ActiveTests();

  private static final MailCollector COLLECTOR = new MailCollector();

  // Taking the mails from a GreenMail instance and deciding their owner is one atomic step, as are
  // starting and finishing tests; otherwise a test finishing in between could get the mails of
  // another test.
  private static final Object LOCK = new Object();

  private MailOwnership() {}

  static void startRecording(List<GreenMailOperations> greenMails) {
    for (GreenMailOperations greenMail : greenMails) {
      COLLECTOR.startRecording(greenMail);
    }
  }

  /** Starts a test, identified by its key in {@link ActiveTests}, with each GreenMail instance. */
  static void startTest(List<GreenMailOperations> greenMails, String key, MailOwner test) {
    synchronized (LOCK) {
      for (GreenMailOperations greenMail : greenMails) {
        ACTIVE_TESTS.start(greenMail, key, test);
      }
    }
  }

  static void finishTest(List<GreenMailOperations> greenMails, String key) {
    synchronized (LOCK) {
      for (GreenMailOperations greenMail : greenMails) {
        ACTIVE_TESTS.finish(greenMail, key);
      }
    }
  }

  /**
   * Takes the new mails of a GreenMail instance and decides their owner, or returns {@code null}
   * when there are none. Mails still being delivered are taken later, without waiting for them.
   */
  static OwnedMails takeNewMails(
      GreenMailOperations greenMail, MailOwner intended, String intendedKey) {
    synchronized (LOCK) {
      MailOwner owner = ACTIVE_TESTS.ownerOf(greenMail, intended, intendedKey);
      // Mails deleted before the class started, such as by tests without the extension that share
      // the GreenMail instance, are left out, so that they do not fill the viewer.
      boolean withDeleted = owner.phase() != MailOwner.Phase.OUTSIDE_CLASS;
      List<ReceivedMail> mails = COLLECTOR.collectNew(greenMail, withDeleted);
      if (mails.isEmpty()) {
        return null;
      }
      return new OwnedMails(mails, owner);
    }
  }

  static final class OwnedMails {
    final List<ReceivedMail> mails;
    final MailOwner owner;

    OwnedMails(List<ReceivedMail> mails, MailOwner owner) {
      this.mails = mails;
      this.owner = owner;
    }
  }
}
