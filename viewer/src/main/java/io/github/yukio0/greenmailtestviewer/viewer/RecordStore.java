package io.github.yukio0.greenmailtestviewer.viewer;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.yukio0.greenmailtestviewer.viewer.Records.MailRecord;
import io.github.yukio0.greenmailtestviewer.viewer.Records.Source;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Keeps the records of all output directories up to date by looking for changed files twice a
 * second and for new output directories every few seconds, rather than with a WatchService, which
 * does not work on all file systems. The search for output directories runs on a thread of its own,
 * so that a long one does not hold up the scans. Requests read an immutable {@link Snapshot}.
 */
final class RecordStore implements AutoCloseable {

  // A scan reads only the modification times of the run.json and the folders of each run, and then
  // the files that changed, so it can run often and new emails appear soon after a test sends them.
  static final Duration SCAN_INTERVAL = Duration.ofMillis(500);

  // A search walks the directories below the --dir directories, which takes long in a large
  // project. The next one waits DISCOVERY_WAIT_FACTOR times as long as the last one took, so that
  // the searches take little of the time, but within these bounds.
  static final Duration MIN_DISCOVERY_INTERVAL = Duration.ofSeconds(5);
  static final Duration MAX_DISCOVERY_INTERVAL = Duration.ofSeconds(30);
  private static final int DISCOVERY_WAIT_FACTOR = 20;

  private static final int READ_AHEAD_THREADS = 8;

  private static final Logger LOGGER = System.getLogger(RecordStore.class.getName());

  static final String PERMISSION_DENIED =
      "Cannot read {0}: permission denied, so its records are not shown. Start the viewer as a user"
          + " who can read it.";

  static final String LISTING_DENIED =
      "Cannot list {0}: permission denied. The records already read from it are kept, but nothing"
          + " new is read from it. Start the viewer as a user who can read it.";

  private static final String SEARCH_DENIED =
      "Cannot look for output directories in {0}: permission denied. Directories found earlier are"
          + " kept, but no new ones are found. Start the viewer as a user who can read it.";

  private static final String OUTPUT_DIRECTORY_NOT_LISTED =
      "Cannot look for other output directories below {0}: permission denied.";

  private final List<Path> roots;
  private final SourceFinder finder;
  private final ObjectMapper mapper =
      new ObjectMapper().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
  private final MailReader mailReader;
  private final Warnings warnings = new Warnings();
  private final ExecutorService readAhead = readAheadPool();
  private final Map<Path, SourceReader> readers = new LinkedHashMap<>();
  private final MarkerFiles markers = new MarkerFiles(mapper, warnings);
  // Deleted output directories, such as by "gradle clean", are checked at every scan, so that the
  // results of "gradle clean test" appear within seconds.
  private final Set<Path> deleted = new LinkedHashSet<>();
  // Added to by requests, which do not wait for a scan.
  private final Set<MailRecord> mailsToReadAgain = ConcurrentHashMap.newKeySet();
  private long revision;
  // A scan that failed midway may have read changes that it did not publish.
  private boolean unpublished;
  private volatile Snapshot snapshot = new Snapshot(0, List.of());
  private List<String> discoveryProblems = List.of();
  private volatile List<String> problems = List.of();
  private volatile Duration lastSearch = Duration.ZERO;
  // When the next search is due, in System.nanoTime(). Set by start(), and then by the searcher.
  private long nextSearch;
  private volatile ScheduledExecutorService scanner;
  private volatile ScheduledExecutorService searcher;
  private volatile boolean closed;

  RecordStore(List<Path> roots) {
    this(roots, new SourceFinder());
  }

  RecordStore(List<Path> roots, SourceFinder finder) {
    this(roots, finder, new MailReader());
  }

  RecordStore(List<Path> roots, SourceFinder finder, MailReader mailReader) {
    this.roots = List.copyOf(roots);
    this.finder = finder;
    this.mailReader = mailReader;
  }

  Snapshot snapshot() {
    return snapshot;
  }

  List<String> problems() {
    return problems;
  }

  /**
   * Has the next scans read a mail again, such as when its file changed. The scans look at the
   * files of the mails that they read only once after each change of their folder, so that finished
   * runs cost almost nothing. A file changed in place does not change its folder.
   */
  void readAgain(MailRecord mail) {
    mailsToReadAgain.add(mail);
  }

  /**
   * How long the next search for output directories waits after the last one. A new output
   * directory may take a little longer to be found, as the search itself takes time, and whether
   * the wait is over is checked at every {@link #SCAN_INTERVAL}.
   *
   * @return the wait for the next search
   */
  Duration discoveryInterval() {
    return discoveryInterval(lastSearch);
  }

  static Duration discoveryInterval(Duration searchTime) {
    Duration wait = searchTime.multipliedBy(DISCOVERY_WAIT_FACTOR);
    if (wait.compareTo(MIN_DISCOVERY_INTERVAL) < 0) {
      return MIN_DISCOVERY_INTERVAL;
    }
    return wait.compareTo(MAX_DISCOVERY_INTERVAL) > 0 ? MAX_DISCOVERY_INTERVAL : wait;
  }

  synchronized boolean refresh(boolean discover) {
    return refreshWith(discover ? search() : null);
  }

  /** Looks for output directories, and then reads them. Only the reading holds the lock. */
  void searchAndRefresh() {
    refreshUnlessClosed(true);
  }

  // Reads the output directories that the search found, unless discovery is null.
  private synchronized boolean refreshWith(Discovery discovery) {
    boolean changed = unpublished;
    unpublished = true;
    if (discovery != null) {
      changed |= discoverSources(discovery);
    }
    changed |= readWrittenAgain();
    for (Iterator<MailRecord> it = mailsToReadAgain.iterator(); it.hasNext(); ) {
      MailRecord mail = it.next();
      it.remove();
      for (SourceReader reader : readers.values()) {
        reader.readAgain(mail);
      }
    }
    for (Iterator<SourceReader> it = readers.values().iterator(); it.hasNext(); ) {
      SourceReader reader = it.next();
      SourceFinder.Found again = finder.foundAgain(reader.directory(), roots);
      if (again == null) {
        it.remove();
        forgetDeleted(reader);
        changed = true;
        continue;
      }
      changed |= reader.foundAt(again);
      changed |= reader.scan();
    }
    List<String> current = new ArrayList<>(discoveryProblems);
    for (SourceReader reader : readers.values()) {
      current.addAll(reader.problems());
    }
    problems = List.copyOf(current);
    if (changed) {
      revision++;
      List<Source> sources = new ArrayList<>();
      for (SourceReader reader : readers.values()) {
        sources.add(reader.toSource());
      }
      sources.sort(Comparator.comparing(Source::name).thenComparing(Source::path));
      snapshot = new Snapshot(revision, sources);
    }
    unpublished = false;
    return changed;
  }

  /**
   * Walks the directories for output directories, without the lock, so that the scans go on
   * meanwhile. What it found may have changed since, so it is checked again when it is read.
   */
  private Discovery search() {
    long start = System.nanoTime();
    List<String> searchProblems = new ArrayList<>();
    List<SourceFinder.Found> found =
        finder.find(
            roots,
            (directory, outputDirectory) ->
                searchProblems.add(
                    outputDirectory
                        ? warnings.warnOnce(
                            "denied-below:" + directory, OUTPUT_DIRECTORY_NOT_LISTED, directory)
                        : warnings.warnOnce("denied:" + directory, SEARCH_DENIED, directory)));
    lastSearch = Duration.ofNanos(System.nanoTime() - start);
    return new Discovery(found, searchProblems);
  }

  private boolean discoverSources(Discovery discovery) {
    boolean changed = false;
    List<String> newProblems = new ArrayList<>(discovery.problems);
    Map<Path, SourceFinder.Found> found = new LinkedHashMap<>();
    for (SourceFinder.Found source : discovery.found) {
      found.put(source.directory(), source);
    }
    Set<Path> unsupported = new HashSet<>();
    for (Iterator<SourceReader> it = readers.values().iterator(); it.hasNext(); ) {
      SourceReader reader = it.next();
      Path directory = reader.directory();
      // An output directory that the search no longer finds but that still exists is kept, such as
      // when a parent directory cannot be listed.
      if (found.containsKey(directory) || finder.foundAgain(directory, roots) != null) {
        if (!markers.isStillSupported(directory, newProblems)) {
          LOGGER.log(
              Level.INFO,
              "Stopped reading the records in {0}: its marker file changed.",
              directory);
          it.remove();
          unsupported.add(directory);
          changed = true;
        }
        continue;
      }
      it.remove();
      changed = true;
      forgetDeleted(reader);
    }
    for (SourceFinder.Found source : found.values()) {
      if (readers.containsKey(source.directory())
          || unsupported.contains(source.directory())
          || !markers.isSupported(source.directory(), newProblems)) {
        continue;
      }
      read(source);
      changed = true;
    }
    discoveryProblems = List.copyOf(newProblems);
    return changed;
  }

  private void forgetDeleted(SourceReader reader) {
    LOGGER.log(
        Level.INFO,
        "Stopped reading the records in {0}: the output directory can no longer be found.",
        reader.directory());
    markers.forget(reader.directory());
    deleted.add(reader.directory());
  }

  private boolean readWrittenAgain() {
    boolean changed = false;
    for (Iterator<Path> it = deleted.iterator(); it.hasNext(); ) {
      Path directory = it.next();
      if (readers.containsKey(directory)) {
        it.remove();
        continue;
      }
      SourceFinder.Found source = finder.foundAgain(directory, roots);
      if (source != null && markers.isSupported(directory, new ArrayList<>())) {
        it.remove();
        read(source);
        changed = true;
      }
    }
    return changed;
  }

  private void read(SourceFinder.Found source) {
    LOGGER.log(Level.INFO, "Reading records in {0}", source.directory());
    markers.remember(source.directory());
    readers.put(
        source.directory(),
        new SourceReader(
            sourceId(source.directory()), source, mapper, mailReader, warnings, readAhead));
  }

  private static ExecutorService readAheadPool() {
    ThreadPoolExecutor pool =
        new ThreadPoolExecutor(
            READ_AHEAD_THREADS,
            READ_AHEAD_THREADS,
            30,
            TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(),
            task -> {
              Thread thread = new Thread(task, "greenmail-test-viewer-reader");
              thread.setDaemon(true);
              return thread;
            });
    pool.allowCoreThreadTimeOut(true);
    return pool;
  }

  static String sourceId(Path directory) {
    try {
      byte[] hash =
          MessageDigest.getInstance("SHA-256")
              .digest(directory.toString().getBytes(StandardCharsets.UTF_8));
      StringBuilder id = new StringBuilder("s");
      for (int i = 0; i < 5; i++) {
        id.append(String.format("%02x", hash[i]));
      }
      return id.toString();
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }

  synchronized void start() {
    runScan(this::searchAndRefresh);
    // Not counted: the first search reads the directories into the file cache of the system, so it
    // takes longer than the next ones, and would make the wait for the next one too long.
    lastSearch = Duration.ZERO;
    if (closed) {
      return;
    }
    ScheduledExecutorService scans = singleThreadScheduler("greenmail-test-viewer-scanner");
    ScheduledExecutorService searches = singleThreadScheduler("greenmail-test-viewer-searcher");
    scanner = scans;
    searcher = searches;
    long scanMillis = SCAN_INTERVAL.toMillis();
    scans.scheduleWithFixedDelay(
        () -> runScan(() -> refreshUnlessClosed(false)),
        scanMillis,
        scanMillis,
        TimeUnit.MILLISECONDS);
    nextSearch = System.nanoTime() + discoveryInterval().toNanos();
    searches.scheduleWithFixedDelay(
        () -> runScan(this::searchIfDue), scanMillis, scanMillis, TimeUnit.MILLISECONDS);
    if (closed) {
      scans.shutdownNow();
      searches.shutdownNow();
    }
  }

  // Checked at every SCAN_INTERVAL, as the wait for the next search depends on how long the last
  // one took. A task that runs again and again goes on after any failure, as runScan catches it,
  // while one that scheduled the next search itself would stop for good if that failed.
  private void searchIfDue() {
    if (System.nanoTime() - nextSearch < 0) {
      return;
    }
    try {
      searchAndRefresh();
    } finally {
      nextSearch = System.nanoTime() + discoveryInterval().toNanos();
    }
  }

  private static ScheduledExecutorService singleThreadScheduler(String threadName) {
    return Executors.newSingleThreadScheduledExecutor(task -> {
      Thread thread = new Thread(task, threadName);
      thread.setDaemon(true);
      return thread;
    });
  }

  // Once the store is closed, what a scan or a search throws is dropped, as close() may stop what
  // they use. The search runs within the try, but before refreshWith takes the lock.
  private void refreshUnlessClosed(boolean discover) {
    if (closed) {
      return;
    }
    try {
      refreshWith(discover ? search() : null);
    } catch (RuntimeException e) {
      if (!closed) {
        throw e;
      }
    }
  }

  boolean isClosed() {
    return closed;
  }

  // Catches errors too; otherwise they would stop the scheduled scans for good.
  static void runScan(Runnable scan) {
    try {
      scan.run();
    } catch (RuntimeException | Error e) {
      LOGGER.log(Level.WARNING, "Could not read the records.", e);
    }
  }

  @Override
  public void close() {
    closed = true;
    for (ScheduledExecutorService running : Arrays.asList(scanner, searcher)) {
      if (running != null) {
        running.shutdownNow();
      }
    }
    for (Runnable notStarted : readAhead.shutdownNow()) {
      if (notStarted instanceof Future) {
        ((Future<?>) notStarted).cancel(false);
      }
    }
  }

  // The output directories that a search found, and the problems that it ran into.
  private static final class Discovery {
    private final List<SourceFinder.Found> found;
    private final List<String> problems;

    Discovery(List<SourceFinder.Found> found, List<String> problems) {
      this.found = found;
      this.problems = problems;
    }
  }
}
