package io.github.yukio0.greenmailtestviewer.viewer;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.yukio0.greenmailtestviewer.viewer.OutputFiles.LinkedFileException;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Checks the marker files of the output directories, which tell whether the viewer can read their
 * records, and checks one again once it changed. Used under the lock of the {@link RecordStore}.
 */
final class MarkerFiles {

  private static final String BROKEN_MARKER =
      "Skipping {0}: its marker file {1} is broken ({2}). Delete the file; the extension will write"
          + " it again the next time the tests run.";

  private final ObjectMapper mapper;
  private final Warnings warnings;
  // The contents of the marker files when last checked, so that a changed one is checked again.
  private final Map<Path, byte[]> contents = new HashMap<>();

  MarkerFiles(ObjectMapper mapper, Warnings warnings) {
    this.mapper = mapper;
    this.warnings = warnings;
  }

  /**
   * Whether the viewer can read the records of an output directory. The problems of its marker file
   * are added to {@code problems}.
   */
  boolean isSupported(Path directory, List<String> problems) {
    Path marker = directory.resolve(SourceFinder.MARKER_FILE_NAME);
    JsonNode json;
    try {
      json = mapper.readTree(read(directory));
    } catch (LinkedFileException e) {
      problems.add(warnings.warnOnce("link:" + marker, OutputFiles.LINKED, marker));
      return false;
    } catch (AccessDeniedException e) {
      problems.add(warnings.warnOnce("denied:" + marker, RecordStore.PERMISSION_DENIED, marker));
      return false;
    } catch (NoSuchFileException e) {
      return false;
    } catch (JsonProcessingException e) {
      problems.add(
          warnings.warnOnce(
              "broken:" + marker, BROKEN_MARKER, directory, marker, e.getOriginalMessage()));
      return false;
    } catch (IOException e) {
      problems.add(
          warnings.warnOnce(
              "unreadable:" + marker,
              "Cannot read {0} ({1}). The viewer will retry on the next scan.",
              marker,
              e.toString()));
      return false;
    }
    String broken =
        json == null || json.isMissingNode()
            ? "empty"
            : !json.isObject() ? "not a JSON object" : RecordFileReader.brokenFormatVersion(json);
    if (broken != null) {
      problems.add(warnings.warnOnce("broken:" + marker, BROKEN_MARKER, directory, marker, broken));
      return false;
    }
    String unsupported = RecordFileReader.unsupportedFormat(json, directory);
    if (unsupported != null) {
      problems.add(warnings.warnOnce("format:" + directory, unsupported));
      return false;
    }
    return true;
  }

  /**
   * Whether the viewer can still read the records of an output directory that it reads. Its marker
   * file is checked again only if it changed, and forgotten if it is no longer supported.
   */
  boolean isStillSupported(Path directory, List<String> problems) {
    if (!changed(directory)) {
      return true;
    }
    if (isSupported(directory, problems)) {
      remember(directory);
      return true;
    }
    forget(directory);
    return false;
  }

  /** Remembers the marker file of an output directory whose records the viewer starts to read. */
  void remember(Path directory) {
    try {
      contents.put(directory, read(directory));
    } catch (IOException e) {
      contents.remove(directory);
    }
  }

  void forget(Path directory) {
    contents.remove(directory);
  }

  // Compared by content, because a change within one second may keep the same time and size.
  private boolean changed(Path directory) {
    try {
      return !Arrays.equals(contents.get(directory), read(directory));
    } catch (IOException e) {
      return false;
    }
  }

  // Not through a link, as the parse error of another file would tell some of its content.
  private static byte[] read(Path directory) throws IOException {
    return OutputFiles.read(directory, directory.resolve(SourceFinder.MARKER_FILE_NAME));
  }
}
