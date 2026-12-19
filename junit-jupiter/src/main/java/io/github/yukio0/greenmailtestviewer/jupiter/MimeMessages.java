package io.github.yukio0.greenmailtestviewer.jupiter;

import com.icegreen.greenmail.mail.MovingMessage;
import com.icegreen.greenmail.store.StoredMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/**
 * Reads the mails of GreenMail without naming their type, which is the {@code MimeMessage} of
 * {@code javax.mail} in GreenMail 1.6 and of {@code jakarta.mail} in later versions, so that the
 * extension works with both. The methods that return or take a mail name its type in their
 * signature, so they are called by reflection.
 */
final class MimeMessages {

  private static final Method STORED_MAIL = method(StoredMessage.class, "getMimeMessage");
  private static final Method MOVING_MAIL = method(MovingMessage.class, "getMessage");
  // Of the MimeMessage class of this GreenMail, which is public, so that it can be called also on a
  // subclass that is not.
  private static final Method WRITE_TO =
      method(STORED_MAIL.getReturnType(), "writeTo", OutputStream.class);

  private MimeMessages() {}

  /** The mail that GreenMail stored. */
  static Object of(StoredMessage message) {
    return call(STORED_MAIL, message);
  }

  /** The mail that GreenMail delivers. */
  static Object of(MovingMessage message) {
    return call(MOVING_MAIL, message);
  }

  /** The mail in MIME format, as it would be sent. */
  static byte[] raw(Object mail) throws IOException {
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    try {
      WRITE_TO.invoke(mail, out);
    } catch (InvocationTargetException e) {
      Throwable cause = e.getCause();
      if (cause instanceof IOException) {
        throw (IOException) cause;
      }
      throwIfUnchecked(cause);
      // A MessagingException.
      throw new IOException(cause.getMessage(), cause);
    } catch (IllegalAccessException e) {
      throw new IllegalStateException(e);
    }
    return out.toByteArray();
  }

  private static Object call(Method method, Object target) {
    try {
      return method.invoke(target);
    } catch (InvocationTargetException e) {
      throwIfUnchecked(e.getCause());
      throw new IllegalStateException(e.getCause());
    } catch (IllegalAccessException e) {
      throw new IllegalStateException(e);
    }
  }

  private static void throwIfUnchecked(Throwable throwable) {
    if (throwable instanceof RuntimeException) {
      throw (RuntimeException) throwable;
    }
    if (throwable instanceof Error) {
      throw (Error) throwable;
    }
  }

  // A missing method is a LinkageError, as when it is called directly, so that recording stops
  // with the warning that the version of GreenMail is not supported.
  private static Method method(Class<?> type, String name, Class<?>... parameters) {
    try {
      return type.getMethod(name, parameters);
    } catch (NoSuchMethodException e) {
      throw new NoSuchMethodError(type.getName() + "." + name);
    }
  }
}
