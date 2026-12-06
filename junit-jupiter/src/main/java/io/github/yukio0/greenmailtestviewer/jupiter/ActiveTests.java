package io.github.yukio0.greenmailtestviewer.jupiter;

import com.icegreen.greenmail.base.GreenMailOperations;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The tests currently running with each GreenMail instance, so that mails that arrive while several
 * of them use the same instance are recorded as ambiguous rather than given to the wrong test.
 */
final class ActiveTests {

  private final Map<GreenMailOperations, Map<String, MailOwner>> testsByGreenMail =
      new IdentityHashMap<>();

  synchronized void start(GreenMailOperations greenMail, String key, MailOwner test) {
    testsByGreenMail.computeIfAbsent(greenMail, ignored -> new LinkedHashMap<>()).put(key, test);
  }

  synchronized void finish(GreenMailOperations greenMail, String key) {
    Map<String, MailOwner> tests = testsByGreenMail.get(greenMail);
    if (tests != null) {
      tests.remove(key);
      if (tests.isEmpty()) {
        testsByGreenMail.remove(greenMail);
      }
    }
  }

  /** Finishes the tests whose key starts with the prefix, such as those of one JUnit execution. */
  synchronized void finishAll(String keyPrefix) {
    Iterator<Map<String, MailOwner>> all = testsByGreenMail.values().iterator();
    while (all.hasNext()) {
      Map<String, MailOwner> tests = all.next();
      tests.keySet().removeIf(key -> key.startsWith(keyPrefix));
      if (tests.isEmpty()) {
        all.remove();
      }
    }
  }

  /**
   * The owner of the mails just collected from a GreenMail instance: the intended owner, unless
   * other tests are using the same instance at the same time. Then the mails are ambiguous, and the
   * intended owner is the first of their candidates, also when it is a class or no class, such as
   * for mails collected after {@code @AfterAll}. A {@code @TestFactory} method does not count as
   * another test for its own dynamic tests.
   */
  synchronized MailOwner ownerOf(
      GreenMailOperations greenMail, MailOwner intended, String intendedKey) {
    Map<String, MailOwner> running = testsByGreenMail.get(greenMail);
    if (running == null || running.isEmpty()) {
      return intended;
    }
    List<MailOwner> candidates = new ArrayList<>();
    candidates.add(intended);
    for (Map.Entry<String, MailOwner> test : running.entrySet()) {
      String key = test.getKey();
      boolean enclosesIntended = intendedKey != null && intendedKey.startsWith(key + "/");
      if (!key.equals(intendedKey) && !enclosesIntended) {
        candidates.add(test.getValue());
      }
    }
    if (candidates.size() == 1) {
      return intended;
    }
    return MailOwner.ambiguous(candidates);
  }
}
