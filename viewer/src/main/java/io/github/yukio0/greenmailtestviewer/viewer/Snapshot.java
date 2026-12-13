package io.github.yukio0.greenmailtestviewer.viewer;

import io.github.yukio0.greenmailtestviewer.viewer.Records.MailRecord;
import io.github.yukio0.greenmailtestviewer.viewer.Records.Run;
import io.github.yukio0.greenmailtestviewer.viewer.Records.Source;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The records of all output directories at one revision of the {@link RecordStore}, which requests
 * read. Immutable, with the sources, runs and mails indexed by their IDs.
 */
final class Snapshot {
  private final long revision;
  private final List<Source> sources;
  private final Map<String, Source> sourcesById = new HashMap<>();
  private final Map<String, Run> runsById = new HashMap<>();
  private final Map<String, Source> sourcesByRunId = new HashMap<>();
  private final Map<String, MailRecord> mailsById = new HashMap<>();
  private final Map<String, Run> runsByMailId = new HashMap<>();

  Snapshot(long revision, List<Source> sources) {
    this.revision = revision;
    this.sources = List.copyOf(sources);
    for (Source source : sources) {
      sourcesById.put(source.id(), source);
      for (Run run : source.runs()) {
        runsById.put(run.id(), run);
        sourcesByRunId.put(run.id(), source);
        for (MailRecord mail : run.mails()) {
          mailsById.put(mail.id(), mail);
          runsByMailId.put(mail.id(), run);
        }
      }
    }
  }

  long revision() {
    return revision;
  }

  List<Source> sources() {
    return sources;
  }

  Source source(String id) {
    return sourcesById.get(id);
  }

  Run run(String id) {
    return runsById.get(id);
  }

  Source sourceOfRun(String runId) {
    return sourcesByRunId.get(runId);
  }

  MailRecord mail(String id) {
    return mailsById.get(id);
  }

  Run runOfMail(String mailId) {
    return runsByMailId.get(mailId);
  }
}
