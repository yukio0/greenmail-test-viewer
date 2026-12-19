package io.github.yukio0.greenmailtestviewer.viewer;

import io.github.yukio0.greenmailtestviewer.viewer.Records.MailRecord;
import io.github.yukio0.greenmailtestviewer.viewer.Records.Run;
import io.github.yukio0.greenmailtestviewer.viewer.Records.Source;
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
    return mail.isTestMail() || mail.isOutsideTestMail();
  }

  static Counterparts of(Source source, Run runOfMail, MailRecord mail) {
    List<Run> all = source.runs();
    int own = all.indexOf(runOfMail);
    List<RunMails> runs = new ArrayList<>();
    RunMails before = null;
    RunMails after = null;
    if (isComparable(mail)) {
      int position = inCaptureOrder(runOfMail, mail).indexOf(mail);
      for (int i = all.size() - 1; i >= 0; i--) {
        if (i == own) {
          continue;
        }
        List<MailRecord> mails = inCaptureOrder(all.get(i), mail);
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
    int count = 0;
    for (Run run : source.runs()) {
      if (run != runOfMail && !ResultView.comparableMails(run, mail).isEmpty()) {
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

  // The mails of the run that the mail is compared with, in the order in which they were
  // captured, as the list shows them.
  private static List<MailRecord> inCaptureOrder(Run run, MailRecord mail) {
    List<MailRecord> mails = new ArrayList<>(ResultView.comparableMails(run, mail));
    mails.sort(
        Comparator.comparing((MailRecord other) -> other.capturedAtOrStartOf(run))
            .thenComparing(MailRecord::id));
    return mails;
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
