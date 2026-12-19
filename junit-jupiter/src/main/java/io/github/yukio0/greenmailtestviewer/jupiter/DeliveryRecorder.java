package io.github.yukio0.greenmailtestviewer.jupiter;

import com.icegreen.greenmail.Managers;
import com.icegreen.greenmail.imap.ImapHostManager;
import com.icegreen.greenmail.mail.MailAddress;
import com.icegreen.greenmail.mail.MovingMessage;
import com.icegreen.greenmail.store.MailFolder;
import com.icegreen.greenmail.store.StoredMessage;
import com.icegreen.greenmail.user.GreenMailUser;
import com.icegreen.greenmail.user.MessageDeliveryHandler;
import com.icegreen.greenmail.user.UserException;
import com.icegreen.greenmail.user.UserManager;
import java.lang.ref.SoftReference;
import java.lang.ref.WeakReference;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Records which SMTP transaction each stored copy of a mail belongs to, which transactions are
 * still being delivered, and the stored copies themselves.
 *
 * <p>GreenMail stores one copy per recipient. Wrapping its {@link MessageDeliveryHandler}
 * distinguishes the copies of one transaction from identical mails sent separately, and lets a
 * collection skip a transaction until every recipient has its copy. Keeping the stored copies lets
 * a collection take a mail that was deleted before it, for example by a test that purges GreenMail
 * or deletes the user, or by a POP3 client.
 */
final class DeliveryRecorder {

  // GreenMail 2.1.18 and later still deliver a mail to the other recipients when one of them fails,
  // and earlier versions stop there. Only the later ones have delivery status notifications.
  private static final boolean DELIVERS_AFTER_FAILURE = hasMethod("getDsnRecipientParameters");

  private final Map<MailFolder, Inbox> inboxes = new WeakHashMap<>();
  // Held by GreenMail instance, so that the copies in the inbox of a user that a test deleted are
  // still there for a collection after GreenMail let go of the inbox.
  private final Map<UserManager, Set<Inbox>> inboxesWithCopies = new WeakHashMap<>();
  private final Map<MovingMessage, Transaction> transactions = new WeakHashMap<>();
  // One transaction per GreenMail instance is enough: GreenMail delivers one mail to all its
  // recipients before the next, as SmtpManager.send is synchronized. A transaction whose end was
  // missed is also let go when the next one starts.
  private final Map<UserManager, Transaction> delivering = new WeakHashMap<>();
  private long lastTransactionId;

  // When a test wraps the handler again, only the outer handler records the delivery.
  private final ThreadLocal<Boolean> recording = ThreadLocal.withInitial(() -> false);

  synchronized void startRecording(Managers managers) {
    UserManager userManager = managers.getUserManager();
    MessageDeliveryHandler current = userManager.getMessageDeliveryHandler();
    if (current instanceof RecordingHandler && ((RecordingHandler) current).owner() == this) {
      return;
    }
    userManager.setMessageDeliveryHandler(
        new RecordingHandler(current, userManager, managers.getImapHostManager()));
  }

  /**
   * The transactions that have now been delivered to all their recipients, taken before a
   * collection reads the mailboxes.
   */
  synchronized Delivered delivered() {
    Set<Long> unfinished = new HashSet<>();
    for (Transaction transaction : delivering.values()) {
      unfinished.add(transaction.id);
    }
    return new Delivered(lastTransactionId, unfinished);
  }

  synchronized Long transactionOf(MailFolder folder, long uid) {
    Inbox inbox = inboxes.get(folder);
    Copy copy = inbox == null ? null : inbox.copies.get(uid);
    return copy == null ? null : copy.transaction;
  }

  /** The copies delivered to the folder, or {@code null} if none was delivered to it. */
  synchronized Inbox inboxOf(MailFolder folder) {
    return inboxes.get(folder);
  }

  /**
   * The inboxes of the GreenMail instance with copies that were not forgotten yet, also those of
   * users deleted since.
   */
  synchronized List<Inbox> inboxesWithCopies(UserManager userManager) {
    Set<Inbox> withCopies = inboxesWithCopies.get(userManager);
    return withCopies == null ? List.of() : new ArrayList<>(withCopies);
  }

  /** The copies stored in the inbox that were not forgotten yet, by their UID. */
  synchronized Map<Long, Copy> copiesIn(Inbox inbox) {
    return new HashMap<>(inbox.copies);
  }

  synchronized void forget(MailFolder folder, long uid) {
    Inbox inbox = inboxes.get(folder);
    if (inbox != null) {
      forget(inbox, uid);
    }
  }

  synchronized void forget(Inbox inbox, long uid) {
    inbox.copies.remove(uid);
    inbox.releaseIfEmpty();
  }

  private synchronized Transaction transactionOf(
      MovingMessage message, MailAddress address, UserManager userManager) {
    Transaction transaction = transactions.get(message);
    if (transaction == null) {
      transaction = new Transaction(++lastTransactionId, recipientsFrom(message, address));
      transactions.put(message, transaction);
      delivering.put(userManager, transaction);
    }
    return transaction;
  }

  // Called by reflection, because GreenMail 2.1.0 returns a List and later versions a Set. Returns
  // 1 when the recipients cannot be determined, so that the delivery ends after each copy rather
  // than never.
  private static int recipientsFrom(MovingMessage message, MailAddress address) {
    try {
      Object addresses = MovingMessage.class.getMethod("getToAddresses").invoke(message);
      if (addresses instanceof Collection) {
        Collection<?> all = (Collection<?>) addresses;
        int before = 0;
        for (Object each : all) {
          if (each == address) {
            return all.size() - before;
          }
          before++;
        }
        return Math.max(1, all.size());
      }
    } catch (ReflectiveOperationException | RuntimeException e) {
    }
    return 1;
  }

  static boolean deliversAfterFailure() {
    return DELIVERS_AFTER_FAILURE;
  }

  private static boolean hasMethod(String name) {
    try {
      MovingMessage.class.getMethod(name, MailAddress.class);
      return true;
    } catch (NoSuchMethodException | RuntimeException | LinkageError e) {
      return false;
    }
  }

  /** A copy was stored, or failed to be. The transaction ends with the last copy. */
  private synchronized void handledOne(UserManager userManager, Transaction transaction) {
    transaction.handled++;
    if (transaction.handled >= transaction.recipients) {
      end(userManager, transaction);
    }
  }

  /**
   * A copy could not be delivered. GreenMail that goes on with the other recipients counts it as
   * one of them, so that the transaction ends with the last copy. Otherwise, or after an error that
   * GreenMail does not catch, no other copy comes.
   */
  private synchronized void failedOne(
      UserManager userManager, Transaction transaction, Throwable failure) {
    if (DELIVERS_AFTER_FAILURE && failure instanceof Exception) {
      handledOne(userManager, transaction);
    } else {
      end(userManager, transaction);
    }
  }

  private synchronized void end(UserManager userManager, Transaction transaction) {
    delivering.remove(userManager, transaction);
  }

  private synchronized Copy remember(
      UserManager userManager, MailFolder folder, String address, long uid, long transaction) {
    Inbox inbox = inboxes.get(folder);
    if (inbox == null) {
      Set<Inbox> withCopies =
          inboxesWithCopies.computeIfAbsent(userManager, key -> new HashSet<>());
      inbox = new Inbox(folder, address, withCopies);
      inboxes.put(folder, inbox);
    }
    Copy copy = new Copy(transaction);
    inbox.copies.put(uid, copy);
    inbox.withCopies.add(inbox);
    return copy;
  }

  private synchronized void unremember(MailFolder folder, long uid, Copy copy) {
    Inbox inbox = inboxes.get(folder);
    if (inbox != null) {
      inbox.copies.remove(uid, copy);
      inbox.releaseIfEmpty();
    }
  }

  static final class Delivered {
    private final long lastTransaction;
    private final Set<Long> unfinished;

    Delivered(long lastTransaction, Set<Long> unfinished) {
      this.lastTransaction = lastTransaction;
      this.unfinished = unfinished;
    }

    boolean includes(long transaction) {
      return transaction <= lastTransaction && !unfinished.contains(transaction);
    }
  }

  /**
   * The copies delivered to the inbox of one user. It holds neither the inbox nor GreenMail, so
   * that they can be let go of.
   */
  static final class Inbox {
    private final WeakReference<MailFolder> folder;
    private final String address;
    // The inboxes with copies of its GreenMail instance, which hold it while it has copies.
    private final Set<Inbox> withCopies;
    private final Map<Long, Copy> copies = new HashMap<>();

    private Inbox(MailFolder folder, String address, Set<Inbox> withCopies) {
      this.folder = new WeakReference<>(folder);
      this.address = address;
      this.withCopies = withCopies;
    }

    /**
     * The inbox, or {@code null} if GreenMail let go of it, as it does when its user is deleted.
     */
    MailFolder folder() {
      return folder.get();
    }

    /** The address of the user, which is the recipient of the copies. */
    String address() {
      return address;
    }

    private void releaseIfEmpty() {
      if (copies.isEmpty()) {
        withCopies.remove(this);
      }
    }
  }

  /** A copy of a mail in one mailbox: its transaction, and the mail once GreenMail stored it. */
  static final class Copy {
    private final long transaction;
    // Soft, so that copies that no collection takes, such as those that tests without the extension
    // delete, do not fill the memory. It refers to the mail itself, which GreenMail holds while the
    // copy is in the mailbox, so that the reference is not cleared before the copy is deleted.
    private volatile SoftReference<Object> message;
    // Written before message and read after it.
    private long receivedAt;

    private Copy(long transaction) {
      this.transaction = transaction;
    }

    long transaction() {
      return transaction;
    }

    /** The mail, or {@code null} if it could not be kept. See {@link MimeMessages}. */
    Object message() {
      SoftReference<Object> reference = message;
      return reference == null ? null : reference.get();
    }

    long receivedAt() {
      return receivedAt;
    }

    private void keep(Object message, long receivedAt) {
      if (message != null) {
        this.receivedAt = receivedAt;
        this.message = new SoftReference<>(message);
      }
    }
  }

  private static final class Transaction {
    private final long id;
    private final int recipients;
    private int handled;

    Transaction(long id, int recipients) {
      this.id = id;
      this.recipients = recipients;
    }
  }

  private final class RecordingHandler implements MessageDeliveryHandler {
    private final MessageDeliveryHandler delegate;
    private final UserManager userManager;
    private final ImapHostManager imapHostManager;

    RecordingHandler(
        MessageDeliveryHandler delegate, UserManager userManager, ImapHostManager imapHostManager) {
      this.delegate = delegate;
      this.userManager = userManager;
      this.imapHostManager = imapHostManager;
    }

    DeliveryRecorder owner() {
      return DeliveryRecorder.this;
    }

    // The mail types are named only in the throws clause, which the JVM does not check, so that
    // GreenMail 1.6 with javax.mail works too. See MimeMessages.
    @Override
    public GreenMailUser handle(MovingMessage message, MailAddress mailAddress)
        throws jakarta.mail.MessagingException, UserException {
      if (recording.get()) {
        return delegate.handle(message, mailAddress);
      }
      Transaction transaction;
      try {
        transaction = transactionOf(message, mailAddress, userManager);
      } catch (RuntimeException | LinkageError e) {
        return delegate.handle(message, mailAddress);
      }
      GreenMailUser user;
      recording.set(true);
      try {
        user = delegate.handle(message, mailAddress);
      } catch (Throwable e) {
        // Rethrown as it is. Catching MessagingException by name would fail with GreenMail 1.6.
        failedOne(userManager, transaction, e);
        throw e;
      } finally {
        recording.set(false);
      }
      // A proxy, so that methods that later GreenMail versions add still work.
      return (GreenMailUser)
          Proxy.newProxyInstance(
              GreenMailUser.class.getClassLoader(),
              new Class<?>[] {GreenMailUser.class},
              (proxy, method, args) ->
                  isDeliveryOf(method, args, message) && !recording.get()
                      ? deliver(user, method, args, message, transaction)
                      : invoke(user, method, args));
    }

    private Object deliver(
        GreenMailUser user,
        Method method,
        Object[] args,
        MovingMessage message,
        Transaction transaction)
        throws Throwable {
      MailFolder inbox = inboxOf(user);
      long uid = uidNext(inbox);
      String address = addressOf(user);
      // Remembered before the copy is stored, so that a collection never sees it without its
      // transaction.
      Copy copy =
          uid >= 0 && address != null
              ? remember(userManager, inbox, address, uid, transaction.id)
              : null;
      Object result;
      recording.set(true);
      try {
        result = invoke(user, method, args);
      } catch (Throwable e) {
        keepIfStored(inbox, uid, copy, message);
        failedOne(userManager, transaction, e);
        throw e;
      } finally {
        recording.set(false);
      }
      keepIfStored(inbox, uid, copy, message);
      handledOne(userManager, transaction);
      return result;
    }

    // Kept before the transaction counts as delivered, so that a collection that finds the copy
    // deleted can take it.
    private void keepIfStored(MailFolder inbox, long uid, Copy copy, MovingMessage message) {
      if (copy == null) {
        return;
      }
      if (uidNext(inbox) != uid + 1) {
        unremember(inbox, uid, copy);
        return;
      }
      keep(copy, inbox, uid, message);
    }

    private Object invoke(GreenMailUser user, Method method, Object[] args) throws Throwable {
      try {
        return method.invoke(user, args);
      } catch (InvocationTargetException e) {
        throw e.getCause();
      }
    }

    // Called during GreenMail's delivery, where any error, even a LinkageError, loses the mail.
    private MailFolder inboxOf(GreenMailUser user) {
      try {
        return imapHostManager.getInbox(user);
      } catch (Exception | LinkageError e) {
        return null;
      }
    }

    // Called during GreenMail's delivery, like inboxOf.
    private String addressOf(GreenMailUser user) {
      try {
        return user.getEmail();
      } catch (RuntimeException | LinkageError e) {
        return null;
      }
    }

    private long uidNext(MailFolder folder) {
      if (folder == null) {
        return -1;
      }
      try {
        return folder.getUIDNext();
      } catch (RuntimeException | LinkageError e) {
        return -1;
      }
    }

    // Called during GreenMail's delivery, like inboxOf.
    private void keep(Copy copy, MailFolder inbox, long uid, MovingMessage message) {
      try {
        StoredMessage stored = inbox.getMessage(uid);
        if (stored != null) {
          Date receivedDate = stored.getReceivedDate();
          copy.keep(MimeMessages.of(stored), receivedDate == null ? 0L : receivedDate.getTime());
        } else {
          // Deleted before the delivery returned. GreenMail stored the message as it was sent.
          copy.keep(MimeMessages.of(message), System.currentTimeMillis());
        }
      } catch (RuntimeException | LinkageError e) {
        // Not kept. A copy still in the inbox is collected from there.
      }
    }

    private boolean isDeliveryOf(Method method, Object[] args, MovingMessage message) {
      return method.getName().equals("deliver")
          && args != null
          && args.length == 1
          && args[0] == message;
    }
  }
}
