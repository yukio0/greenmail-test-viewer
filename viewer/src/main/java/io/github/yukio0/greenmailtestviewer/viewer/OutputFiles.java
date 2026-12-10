package io.github.yukio0.greenmailtestviewer.viewer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Keeps the viewer to the files of an output directory: a link in it, or a junction on Windows, is
 * not followed, so that it cannot make the viewer read, and serve, a file elsewhere. The output
 * directory itself may be reached through links, as the user chose where to look.
 */
final class OutputFiles {

  static final String LINKED =
      "Skipping {0}: it is a link, or is in a directory that is a link, and the viewer reads only"
          + " the files in the output directory itself.";

  private OutputFiles() {}

  /** The content of a file of the output directory. */
  static byte[] read(Path outputDirectory, Path file) throws IOException {
    requireInside(outputDirectory, file);
    return Files.readAllBytes(file);
  }

  /**
   * The modification time and size of a file, which change when it is replaced, or null if they
   * cannot be read. Not through a link, as the files are not read through one.
   */
  static String version(Path file) {
    try {
      BasicFileAttributes attributes =
          Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      return attributes.lastModifiedTime() + ":" + attributes.size();
    } catch (IOException e) {
      return null;
    }
  }

  /**
   * Throws {@link LinkedFileException} when the path, or a directory between the output directory
   * and it, is a link, and {@link NoSuchFileException} when it does not exist.
   */
  // Each name is looked at rather than where the path leads, because finding that out on Windows
  // needs to list the directories, which the user may not be allowed to do.
  static void requireInside(Path outputDirectory, Path path) throws IOException {
    if (!path.startsWith(outputDirectory) || path.equals(outputDirectory)) {
      throw new IllegalArgumentException(path + " is not in " + outputDirectory);
    }
    Path current = outputDirectory;
    for (Path name : outputDirectory.relativize(path)) {
      current = current.resolve(name);
      BasicFileAttributes attributes =
          Files.readAttributes(current, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
      // Java tells a junction on Windows only as a directory that is something else too, as
      // SourceFinder does.
      if (attributes.isSymbolicLink() || (attributes.isDirectory() && attributes.isOther())) {
        throw new LinkedFileException(current);
      }
    }
  }

  static final class LinkedFileException extends IOException {
    private static final long serialVersionUID = 1L;

    LinkedFileException(Path link) {
      super(link + " is a link, which the viewer does not follow");
    }
  }
}
