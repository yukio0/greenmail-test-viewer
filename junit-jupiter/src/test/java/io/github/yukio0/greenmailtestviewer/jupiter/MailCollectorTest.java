package io.github.yukio0.greenmailtestviewer.jupiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.icegreen.greenmail.base.GreenMailOperations;
import com.icegreen.greenmail.imap.ImapHostManager;
import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.user.MessageDeliveryHandler;
import com.icegreen.greenmail.user.UserException;
import com.icegreen.greenmail.user.UserManager;
import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetupTest;
import io.github.yukio0.greenmailtestviewer.jupiter.samples.Mails;
import jakarta.mail.MessagingException;
import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class MailCollectorTest {

  private GreenMail greenMail;

  @BeforeEach
  void startGreenMail() {
    greenMail = new GreenMail(ServerSetupTest.SMTP.dynamicPort());
    greenMail.start();
  }

  @AfterEach
  void stopGreenMail() {
    greenMail.stop();
  }

  @Test
  void returnsTheMailsOfTheOtherUsersWhenOneHasNoInbox() throws Exception {
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    Mails.sendToSeveral(greenMail, "Shared", "a@example.com", "b@example.com", "c@example.com");
    Mails.send(greenMail, "Single");
    GreenMailUser gone = greenMail.setUser("gone@example.com", "secret");
    ImapHostManager imapHostManager = greenMail.getManagers().getImapHostManager();
    imapHostManager.getStore().deleteMailbox(imapHostManager.getInbox(gone));

    List<ReceivedMail> first = collector.collectNew(greenMail);

    assertThat(first)
        .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
        .containsExactlyInAnyOrder(
            tuple("Shared", List.of("a@example.com", "b@example.com", "c@example.com")),
            tuple("Single", List.of("to@example.com")));

    Mails.send(greenMail, "Later");
    assertThat(collector.collectNew(greenMail))
        .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
        .containsExactly(tuple("Later", List.of("to@example.com")));
  }

  @Test
  void collectsAMailOnceItIsDeliveredToAllItsRecipients() throws Exception {
    CountDownLatch goOn = new CountDownLatch(1);
    CountDownLatch deliveringToSecond = pauseBeforeSecondDelivery(greenMail, goOn);
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    ExecutorService threads = Executors.newCachedThreadPool();
    try {
      Future<?> sent = sendSharedFrom(threads);
      await(deliveringToSecond);

      assertThat(collectWithin(threads, collector::collectNew, greenMail)).isEmpty();

      goOn.countDown();
      sent.get(10, TimeUnit.SECONDS);
      assertThat(collector.collectNew(greenMail))
          .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
          .containsExactly(
              tuple("Shared", List.of("a@example.com", "b@example.com", "c@example.com")));
    } finally {
      goOn.countDown();
      threads.shutdownNow();
    }
  }

  @Test
  void collectsAMailWhoseRecordingStartedWhileItWasDelivered() throws Exception {
    CountDownLatch goOn = new CountDownLatch(1);
    CountDownLatch deliveringToSecond = pauseBeforeSecondDelivery(greenMail, goOn);
    MailCollector collector = new MailCollector();
    ExecutorService threads = Executors.newCachedThreadPool();
    try {
      Future<?> sent = sendSharedFrom(threads);
      await(deliveringToSecond);
      collector.startRecording(greenMail);
      goOn.countDown();
      sent.get(10, TimeUnit.SECONDS);

      List<String> recipients = new ArrayList<>();
      for (ReceivedMail mail : collector.collectNew(greenMail)) {
        assertThat(subject(mail)).isEqualTo("Shared");
        recipients.addAll(mail.deliveredTo());
      }
      assertThat(recipients)
          .containsExactlyInAnyOrder("a@example.com", "b@example.com", "c@example.com");
    } finally {
      goOn.countDown();
      threads.shutdownNow();
    }
  }

  @Test
  void collectsTheCopiesOfAMailThatCouldNotBeDeliveredToAll() throws Exception {
    UserManager userManager = greenMail.getUserManager();
    MessageDeliveryHandler delivery = userManager.getMessageDeliveryHandler();
    AtomicInteger deliveries = new AtomicInteger();
    // The recipients that got the mail, as GreenMail does not always deliver in their order.
    Set<String> delivered = ConcurrentHashMap.newKeySet();
    userManager.setMessageDeliveryHandler((message, address) -> {
      if (deliveries.incrementAndGet() == 2) {
        throw new UserException("No such user");
      }
      GreenMailUser user = delivery.handle(message, address);
      if ("Shared".equals(message.getMessage().getSubject())) {
        delivered.add(address.getEmail());
      }
      return user;
    });
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);

    try {
      Mails.sendToSeveral(greenMail, "Shared", "a@example.com", "b@example.com", "c@example.com");
    } catch (MessagingException e) {
      // GreenMail 2.1.17 and earlier stop at the recipient that fails, so that sending fails.
      // Later versions still deliver to the other recipients, and send the sender a delivery
      // status notification.
    }

    List<ReceivedMail> mails = collector.collectNew(greenMail);
    assertThat(delivered).isNotEmpty();
    assertThat(mails)
        .filteredOn(mail -> subject(mail).equals("Shared"))
        .singleElement()
        .satisfies(
            mail -> assertThat(mail.deliveredTo()).containsExactlyInAnyOrderElementsOf(delivered));
  }

  @Test
  void waitsForTheCopiesThatGreenMailDeliversAfterOneFailed() throws Exception {
    // Only GreenMail 2.1.18 and later deliver to the other recipients after a failed copy.
    assumeTrue(DeliveryRecorder.deliversAfterFailure());
    CountDownLatch goOn = new CountDownLatch(1);
    CountDownLatch deliveringToThird = new CountDownLatch(1);
    UserManager userManager = greenMail.getUserManager();
    MessageDeliveryHandler delivery = userManager.getMessageDeliveryHandler();
    AtomicInteger deliveries = new AtomicInteger();
    userManager.setMessageDeliveryHandler((message, address) -> {
      int count = deliveries.incrementAndGet();
      if (count == 2) {
        throw new UserException("No such user");
      }
      if (count == 3) {
        deliveringToThird.countDown();
        await(goOn);
      }
      return delivery.handle(message, address);
    });
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    ExecutorService threads = Executors.newCachedThreadPool();
    try {
      Future<?> sent = sendSharedFrom(threads);
      await(deliveringToThird);

      assertThat(collectWithin(threads, collector::collectNew, greenMail)).isEmpty();

      goOn.countDown();
      sent.get(10, TimeUnit.SECONDS);
      assertThat(collector.collectNew(greenMail))
          .filteredOn(mail -> subject(mail).equals("Shared"))
          .singleElement()
          .satisfies(mail -> assertThat(mail.deliveredTo()).hasSize(2));
    } finally {
      goOn.countDown();
      threads.shutdownNow();
    }
  }

  @Test
  void collectsAMailWhoseEndWasNotSeenOnceTheNextIsDelivered() throws Exception {
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    UserManager userManager = greenMail.getUserManager();
    MessageDeliveryHandler recording = userManager.getMessageDeliveryHandler();
    for (String address : List.of("a@example.com", "b@example.com", "c@example.com")) {
      greenMail.setUser(address, "secret");
    }
    AtomicInteger deliveries = new AtomicInteger();
    userManager.setMessageDeliveryHandler((message, address) ->
        deliveries.incrementAndGet() == 3
            ? userManager.getUserByEmail(address.getEmail())
            : recording.handle(message, address));
    Mails.sendToSeveral(greenMail, "Shared", "a@example.com", "b@example.com", "c@example.com");

    List<ReceivedMail> first = collector.collectNew(greenMail);
    assertThat(first).extracting(MailCollectorTest::subject).containsExactly("Shared");
    assertThat(first.get(0).deliveredTo()).hasSize(1);

    Mails.send(greenMail, "Next");
    List<ReceivedMail> second = collector.collectNew(greenMail);
    assertThat(second).extracting(MailCollectorTest::subject).containsExactly("Shared", "Next");
    assertThat(second.get(0).deliveredTo())
        .hasSize(2)
        .doesNotContainAnyElementsOf(first.get(0).deliveredTo());
  }

  @Test
  void collectsMailsDeletedBeforeTheCollectionInTheOrderTheyArrived() throws Exception {
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    Mails.send(greenMail, "First deleted");
    Mails.send(greenMail, "Second deleted");
    greenMail.purgeEmailFromAllMailboxes();
    Mails.send(greenMail, "Kept");

    assertThat(collector.collectNew(greenMail))
        .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
        .containsExactly(
            tuple("First deleted", List.of("to@example.com")),
            tuple("Second deleted", List.of("to@example.com")),
            tuple("Kept", List.of("to@example.com")));
    assertThat(collector.collectNew(greenMail)).isEmpty();
  }

  @Test
  void collectsAMailOnceWhenItIsDeletedForSomeOfItsRecipients() throws Exception {
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    Mails.sendToSeveral(greenMail, "Shared", "a@example.com", "b@example.com", "c@example.com");
    GreenMailUser b = greenMail.getUserManager().getUserByEmail("b@example.com");
    greenMail.getManagers().getImapHostManager().getInbox(b).deleteAllMessages();

    assertThat(collector.collectNew(greenMail))
        .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
        .containsExactly(
            tuple("Shared", List.of("a@example.com", "b@example.com", "c@example.com")));
  }

  @Test
  void collectsTheMailsOfAUserDeletedBeforeTheCollection() throws Exception {
    assumeTrue(
        createsDeletedUsersAgain(), "GreenMail before 1.6.13 cannot create a deleted user again");
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    Mails.sendToSeveral(greenMail, "Shared", "a@example.com", "b@example.com", "c@example.com");
    Mails.sendTo(greenMail, "Only to b", "b@example.com");
    UserManager userManager = greenMail.getUserManager();
    userManager.deleteUser(userManager.getUserByEmail("b@example.com"));
    // GreenMail creates the user again for this mail.
    Mails.sendTo(greenMail, "To b again", "b@example.com");

    assertThat(collector.collectNew(greenMail))
        .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
        .containsExactlyInAnyOrder(
            tuple("Shared", List.of("a@example.com", "b@example.com", "c@example.com")),
            tuple("Only to b", List.of("b@example.com")),
            tuple("To b again", List.of("b@example.com")));
    assertThat(collector.collectNew(greenMail)).isEmpty();
  }

  @Test
  void collectsTheMailsOfADeletedUserAfterItsInboxIsGarbageCollected() throws Exception {
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    Mails.sendTo(greenMail, "To the deleted user", "gone@example.com");
    UserManager userManager = greenMail.getUserManager();
    GreenMailUser gone = userManager.getUserByEmail("gone@example.com");
    WeakReference<MailFolder> inbox =
        new WeakReference<>(greenMail.getManagers().getImapHostManager().getInbox(gone));
    userManager.deleteUser(gone);
    for (int i = 0; i < 10 && inbox.get() != null; i++) {
      System.gc();
      Thread.sleep(10);
    }
    assumeTrue(inbox.get() == null, "The inbox of the deleted user was not garbage collected");

    assertThat(collector.collectNew(greenMail))
        .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
        .containsExactly(tuple("To the deleted user", List.of("gone@example.com")));
  }

  @Test
  void collectsADeletedCopyOnceTheMailIsDeliveredToAllItsRecipients() throws Exception {
    CountDownLatch goOn = new CountDownLatch(1);
    CountDownLatch deliveringToSecond = pauseBeforeSecondDelivery(greenMail, goOn);
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    ExecutorService threads = Executors.newCachedThreadPool();
    try {
      Future<?> sent = sendSharedFrom(threads);
      await(deliveringToSecond);
      greenMail.purgeEmailFromAllMailboxes();

      assertThat(collectWithin(threads, collector::collectNew, greenMail)).isEmpty();

      goOn.countDown();
      sent.get(10, TimeUnit.SECONDS);
      assertThat(collector.collectNew(greenMail))
          .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
          .containsExactly(
              tuple("Shared", List.of("a@example.com", "b@example.com", "c@example.com")));
    } finally {
      goOn.countDown();
      threads.shutdownNow();
    }
  }

  @Test
  void collectsAMailDeletedBeforeItsDeliveryReturned() throws Exception {
    UserManager userManager = greenMail.getUserManager();
    MessageDeliveryHandler delivery = userManager.getMessageDeliveryHandler();
    userManager.setMessageDeliveryHandler(
        (message, address) -> purgingAfterDelivery(delivery.handle(message, address)));
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);

    Mails.sendToSeveral(
        greenMail, "Deleted at once", "a@example.com", "b@example.com", "c@example.com");

    assertThat(greenMail.getReceivedMessages()).isEmpty();
    assertThat(collector.collectNew(greenMail))
        .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
        .containsExactly(
            tuple("Deleted at once", List.of("a@example.com", "b@example.com", "c@example.com")));
  }

  @Test
  void leavesOutDeletedMailsWhenAskedAndDoesNotCollectThemLater() throws Exception {
    MailCollector collector = new MailCollector();
    collector.startRecording(greenMail);
    Mails.send(greenMail, "Deleted");
    greenMail.purgeEmailFromAllMailboxes();
    Mails.send(greenMail, "Kept");

    assertThat(collector.collectNew(greenMail, false))
        .extracting(MailCollectorTest::subject)
        .containsExactly("Kept");
    assertThat(collector.collectNew(greenMail)).isEmpty();
  }

  @Test
  void theExtensionLeavesOutMailsDeletedBeforeAClassStarted() throws Exception {
    assertThat(MailOwnership.takeNewMails(greenMail, MailOwner.outsideClass(), null)).isNull();
    Mails.send(greenMail, "Deleted");
    greenMail.purgeEmailFromAllMailboxes();
    Mails.send(greenMail, "Kept");

    MailOwnership.OwnedMails taken =
        MailOwnership.takeNewMails(greenMail, MailOwner.outsideClass(), null);

    assertThat(taken.mails).extracting(MailCollectorTest::subject).containsExactly("Kept");
  }

  @Test
  void collectsAnotherGreenMailWhileOneIsDelivering() throws Exception {
    MailCollector collector = new MailCollector();
    assertCollectsAnotherGreenMailWhileOneIsDelivering(collector::collectNew);
  }

  @Test
  void theExtensionTakesTheMailsOfAnotherGreenMailWhileOneIsDelivering() throws Exception {
    assertCollectsAnotherGreenMailWhileOneIsDelivering(greenMail -> {
      MailOwnership.OwnedMails taken =
          MailOwnership.takeNewMails(greenMail, MailOwner.outsideClass(), null);
      return taken == null ? List.of() : taken.mails;
    });
  }

  private void assertCollectsAnotherGreenMailWhileOneIsDelivering(
      Function<GreenMailOperations, List<ReceivedMail>> collect) throws Exception {
    GreenMail other = new GreenMail(ServerSetupTest.SMTP.dynamicPort());
    other.start();
    CountDownLatch goOn = new CountDownLatch(1);
    ExecutorService threads = Executors.newCachedThreadPool();
    try {
      CountDownLatch deliveringToSecond = pauseBeforeSecondDelivery(greenMail, goOn);
      collect.apply(greenMail);
      Mails.send(other, "Other");
      Future<?> sent = sendSharedFrom(threads);
      await(deliveringToSecond);

      assertThat(collectWithin(threads, collect, greenMail)).isEmpty();
      assertThat(collectWithin(threads, collect, other))
          .extracting(MailCollectorTest::subject)
          .containsExactly("Other");

      goOn.countDown();
      sent.get(10, TimeUnit.SECONDS);
      assertThat(collect.apply(greenMail))
          .extracting(MailCollectorTest::subject, ReceivedMail::deliveredTo)
          .containsExactly(
              tuple("Shared", List.of("a@example.com", "b@example.com", "c@example.com")));
    } finally {
      goOn.countDown();
      threads.shutdownNow();
      other.stop();
    }
  }

  private static List<ReceivedMail> collectWithin(
      ExecutorService threads,
      Function<GreenMailOperations, List<ReceivedMail>> collect,
      GreenMailOperations greenMail)
      throws Exception {
    return threads.submit(() -> collect.apply(greenMail)).get(5, TimeUnit.SECONDS);
  }

  private static CountDownLatch pauseBeforeSecondDelivery(
      GreenMail greenMail, CountDownLatch goOn) {
    CountDownLatch deliveringToSecond = new CountDownLatch(1);
    UserManager userManager = greenMail.getUserManager();
    MessageDeliveryHandler delivery = userManager.getMessageDeliveryHandler();
    AtomicInteger deliveries = new AtomicInteger();
    userManager.setMessageDeliveryHandler((message, address) -> {
      if (deliveries.incrementAndGet() == 2) {
        deliveringToSecond.countDown();
        await(goOn);
      }
      return delivery.handle(message, address);
    });
    return deliveringToSecond;
  }

  // Deletes the mail again before the delivery returns, as a client that takes each mail as soon as
  // it arrives can.
  private GreenMailUser purgingAfterDelivery(GreenMailUser user) {
    return (GreenMailUser)
        Proxy.newProxyInstance(
            GreenMailUser.class.getClassLoader(),
            new Class<?>[] {GreenMailUser.class},
            (proxy, method, args) -> {
              Object result;
              try {
                result = method.invoke(user, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
              if (method.getName().equals("deliver")) {
                greenMail.purgeEmailFromAllMailboxes();
              }
              return result;
            });
  }

  private Future<?> sendSharedFrom(ExecutorService thread) {
    return thread.submit(() -> {
      Mails.sendToSeveral(greenMail, "Shared", "a@example.com", "b@example.com", "c@example.com");
      return null;
    });
  }

  private static void await(CountDownLatch latch) {
    try {
      if (!latch.await(10, TimeUnit.SECONDS)) {
        throw new IllegalStateException("Timed out");
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException(e);
    }
  }

  // GreenMail 1.6.13 added the method that deletes the whole mailbox of a user.
  private static boolean createsDeletedUsersAgain() {
    try {
      ImapHostManager.class.getMethod("deletePrivateMailAccount", GreenMailUser.class);
      return true;
    } catch (NoSuchMethodException e) {
      return false;
    }
  }

  private static String subject(ReceivedMail mail) {
    String raw = new String(mail.rawMime(), StandardCharsets.UTF_8);
    for (String line : raw.split("\r\n")) {
      if (line.startsWith("Subject: ")) {
        return line.substring("Subject: ".length());
      }
    }
    return null;
  }
}
