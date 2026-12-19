package io.github.yukio0.greenmailtestviewer.viewer;

import java.util.concurrent.ThreadFactory;

/** Makes the threads of the viewer, which do not keep the JVM running once it is to stop. */
final class DaemonThreads {

  private DaemonThreads() {}

  static ThreadFactory named(String name) {
    return task -> {
      Thread thread = new Thread(task, name);
      thread.setDaemon(true);
      return thread;
    };
  }
}
