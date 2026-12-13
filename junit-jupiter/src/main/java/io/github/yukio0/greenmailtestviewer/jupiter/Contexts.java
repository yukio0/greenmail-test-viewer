package io.github.yukio0.greenmailtestviewer.jupiter;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.extension.ExtensionContext.Namespace;
import org.junit.platform.commons.support.AnnotationSupport;

/**
 * Finds the contexts of a test and of its classes, and the state that the extension keeps in the
 * stores of the contexts.
 */
final class Contexts {

  private static final Namespace NAMESPACE = Namespace.create(GreenMailTestViewerExtension.class);

  private Contexts() {}

  static JUnitExecution execution(ExtensionContext context) {
    return context
        .getRoot()
        .getStore(NAMESPACE)
        .getOrComputeIfAbsent(
            JUnitExecution.class,
            key -> new JUnitExecution(MailOwnership.ACTIVE_TESTS),
            JUnitExecution.class);
  }

  // Keyed by the class: a @Nested class would otherwise find the state of its enclosing class.
  static ClassState classState(ExtensionContext classContext) {
    return classContext
        .getStore(NAMESPACE)
        .getOrComputeIfAbsent(
            "class:" + classContext.getUniqueId(), key -> new ClassState(), ClassState.class);
  }

  /** The states of the class of a context and of the classes that enclose it, innermost first. */
  static List<ClassState> classStates(ExtensionContext context) {
    List<ClassState> states = new ArrayList<>();
    Optional<ExtensionContext> current = Optional.of(classContext(context));
    while (current.isPresent() && current.get().getTestClass().isPresent()) {
      states.add(classState(current.get()));
      current = current.get().getParent();
    }
    return states;
  }

  static TestState testState(ExtensionContext methodContext) {
    return methodContext
        .getStore(NAMESPACE)
        .getOrComputeIfAbsent(TestState.class, key -> new TestState(), TestState.class);
  }

  static ExtensionContext classContext(ExtensionContext context) {
    ExtensionContext current = context;
    while ((current.getTestMethod().isPresent() || !current.getTestClass().isPresent())
        && current.getParent().isPresent()) {
      current = current.getParent().get();
    }
    return current;
  }

  static Optional<ExtensionContext> methodContext(ExtensionContext context) {
    Optional<ExtensionContext> current = Optional.of(context);
    while (current.isPresent()
        && !current.get().getTestMethod().isPresent()
        && !current.get().getTestClass().isPresent()) {
      current = current.get().getParent();
    }
    return current.filter(found -> found.getTestMethod().isPresent());
  }

  static Optional<ExtensionContext> enclosingClassContext(ExtensionContext classContext) {
    return classContext.getParent().filter(parent -> parent.getTestClass().isPresent());
  }

  static boolean isAnnotated(Class<?> testClass) {
    return findAnnotation(testClass).isPresent();
  }

  static Optional<GreenMailTestViewer> findAnnotation(Class<?> testClass) {
    for (Class<?> type = testClass; type != null; type = type.getEnclosingClass()) {
      Optional<GreenMailTestViewer> annotation =
          AnnotationSupport.findAnnotation(type, GreenMailTestViewer.class);
      if (annotation.isPresent()) {
        return annotation;
      }
    }
    return Optional.empty();
  }
}
