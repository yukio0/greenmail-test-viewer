package io.github.yukio0.greenmailtestviewer.viewer;

import io.github.yukio0.greenmailtestviewer.viewer.Records.MailRecord;
import io.github.yukio0.greenmailtestviewer.viewer.Records.Run;
import io.github.yukio0.greenmailtestviewer.viewer.Records.Source;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * The mails of the other runs of a module that a mail can be compared with: those that the same
 * test sent, or for a mail sent outside the tests of a class, those sent outside the tests of the
 * same class. Mails sent outside test classes and ambiguous mails have none.
 *
 * <p>In each run, the mail most like the compared one is suggested: the one with the same subject
 * and recipients, and among equals the one at the closest position in the order in which the test
 * sent them. The suggested run is the latest one before the run of the mail, or else the earliest
 * one after it.
 */
final class Counterparts {

  private final MailRecord mail;
  private final List<RunMails> runs;
  private final RunMails suggested;

  private Counterparts(MailRecord mail, List<RunMails> runs, RunMails suggested) {
    this.mail = mail;
    this.runs = List.copyOf(runs);
    this.suggested = suggested;
  }

  static boolean isComparable(MailRecord mail) {
    return key(mail) != null;
  }

  static Counterparts of(Source source, Run runOfMail, MailRecord mail) {
    String key = key(mail);
    List<Run> all = source.runs();
    int own = all.indexOf(runOfMail);
    List<RunMails> runs = new ArrayList<>();
    RunMails before = null;
    RunMails after = null;
    if (key != null) {
      int position = sameKey(runOfMail, key).indexOf(mail);
      for (int i = all.size() - 1; i >= 0; i--) {
        if (i == own) {
          continue;
        }
        List<MailRecord> mails = sameKey(all.get(i), key);
        if (mails.isEmpty()) {
          continue;
        }
        RunMails run = new RunMails(all.get(i), i < own, mails, mostAlike(mail, position, mails));
        runs.add(run);
        if (i < own && before == null) {
          before = run;
        } else if (i > own) {
          after = run;
        }
      }
    }
    return new Counterparts(mail, runs, before != null ? before : after);
  }

  /** How many other runs have a mail to compare with. */
  static int runCount(Source source, Run runOfMail, MailRecord mail) {
    String key = key(mail);
    if (key == null) {
      return 0;
    }
    int count = 0;
    for (Run run : source.runs()) {
      if (run != runOfMail && hasKey(run, key)) {
        count++;
      }
    }
    return count;
  }

  MailRecord mail() {
    return mail;
  }

  /** Newest first, without the run of the mail. */
  List<RunMails> runs() {
    return runs;
  }

  RunMails suggested() {
    return suggested;
  }

  private static String key(MailRecord mail) {
    String uniqueId = mail.test().uniqueId();
    if (uniqueId == null) {
      return null;
    }
    if (MailRecord.PHASE_TEST.equals(mail.phase())) {
      return "test:" + uniqueId;
    }
    if (MailRecord.PHASE_OUTSIDE_TEST.equals(mail.phase())) {
      return "outsideTest:" + uniqueId;
    }
    return null;
  }

  private static boolean hasKey(Run run, String key) {
    for (MailRecord mail : run.mails()) {
      if (key.equals(key(mail))) {
        return true;
      }
    }
    return false;
  }

  // In the order in which they were captured, as the list shows them.
  private static List<MailRecord> sameKey(Run run, String key) {
    List<MailRecord> mails = new ArrayList<>();
    for (MailRecord mail : run.mails()) {
      if (key.equals(key(mail))) {
        mails.add(mail);
      }
    }
    mails.sort(
        Comparator.comparing((MailRecord mail) -> capturedAt(mail, run))
            .thenComparing(MailRecord::id));
    return mails;
  }

  private static Instant capturedAt(MailRecord mail, Run run) {
    return mail.capturedAt() != null ? mail.capturedAt().instant() : run.startedAt().instant();
  }

  private static MailRecord mostAlike(MailRecord mail, int position, List<MailRecord> mails) {
    MailRecord best = null;
    int bestScore = -1;
    int bestDistance = Integer.MAX_VALUE;
    for (int i = 0; i < mails.size(); i++) {
      MailRecord candidate = mails.get(i);
      int score =
          (Objects.equals(candidate.summary().subject(), mail.summary().subject()) ? 2 : 0)
              + (candidate.summary().to().equals(mail.summary().to()) ? 1 : 0);
      int distance = Math.abs(i - position);
      if (score > bestScore || (score == bestScore && distance < bestDistance)) {
        best = candidate;
        bestScore = score;
        bestDistance = distance;
      }
    }
    return best;
  }

  static final class RunMails {
    private final Run run;
    private final boolean earlier;
    private final List<MailRecord> mails;
    private final MailRecord suggested;

    RunMails(Run run, boolean earlier, List<MailRecord> mails, MailRecord suggested) {
      this.run = run;
      this.earlier = earlier;
      this.mails = List.copyOf(mails);
      this.suggested = suggested;
    }

    Run run() {
      return run;
    }

    /** Whether the run came before the run of the compared mail. */
    boolean earlier() {
      return earlier;
    }

    List<MailRecord> mails() {
      return mails;
    }

    MailRecord suggested() {
      return suggested;
    }
  }
}
