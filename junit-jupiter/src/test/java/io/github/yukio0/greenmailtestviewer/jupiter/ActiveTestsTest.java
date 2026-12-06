package io.github.yukio0.greenmailtestviewer.jupiter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.icegreen.greenmail.base.GreenMailOperations;
import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtensionContext;

class ActiveTestsTest {

  private static final String ENGINE = "[engine:junit-jupiter]";
  private static final String ORDER_ID = ENGINE + "/[class:app.OrderTest]";
  private static final String SIGNUP_ID = ENGINE + "/[class:app.SignupTest]";
  private static final String SENDS_KEY = "1:" + SIGNUP_ID + "/[method:sends()]";
  private static final String RESENDS_KEY = "1:" + SIGNUP_ID + "/[method:resends()]";

  private final ActiveTests activeTests = new ActiveTests();
  private final GreenMailOperations greenMail = greenMail();
  private ExtensionContext orderClass;
  private MailOwner sends;
  private MailOwner resends;

  @BeforeEach
  void createOwners() throws Exception {
    ExtensionContext engine = MailOwnerTest.context(null, ENGINE, "JUnit Jupiter", null, null);
    orderClass = MailOwnerTest.context(engine, ORDER_ID, "OrderTest", OrderTest.class, null);
    ExtensionContext signupClass =
        MailOwnerTest.context(engine, SIGNUP_ID, "SignupTest", SignupTest.class, null);
    sends = test(signupClass, "sends");
    resends = test(signupClass, "resends");
  }

  @Test
  void mailsOfATestThatRunsAloneAreItsOwn() {
    activeTests.start(greenMail, SENDS_KEY, sends);

    assertThat(activeTests.ownerOf(greenMail, sends, SENDS_KEY)).isSameAs(sends);
  }

  @Test
  void mailsTakenOutsideTestsWhileNoTestRunsAreOfTheClass() {
    MailOwner outsideTests = MailOwner.outsideTest(orderClass);

    assertThat(activeTests.ownerOf(greenMail, outsideTests, null)).isSameAs(outsideTests);
  }

  @Test
  void mailsOfATestWhileAnotherTestRunsMayBeOfEither() {
    activeTests.start(greenMail, SENDS_KEY, sends);
    activeTests.start(greenMail, RESENDS_KEY, resends);

    MailOwner owner = activeTests.ownerOf(greenMail, resends, RESENDS_KEY);

    assertThat(owner.phase()).isEqualTo(MailOwner.Phase.AMBIGUOUS);
    assertThat(candidates(owner))
        .extracting(candidate -> candidate.get("phase"), candidate -> candidate.get("testMethod"))
        .containsExactly(tuple("test", "resends"), tuple("test", "sends"));
  }

  @Test
  void mailsTakenOutsideTheTestsOfAClassWhileATestOfAnotherClassRunsMayBeOfEither() {
    activeTests.start(greenMail, SENDS_KEY, sends);

    MailOwner owner = activeTests.ownerOf(greenMail, MailOwner.outsideTest(orderClass), null);

    assertThat(owner.phase()).isEqualTo(MailOwner.Phase.AMBIGUOUS);
    assertThat(candidates(owner))
        .extracting(
            candidate -> candidate.get("phase"),
            candidate -> candidate.get("testClass"),
            candidate -> candidate.get("testMethod"),
            candidate -> candidate.get("uniqueId"))
        .containsExactly(
            tuple("outsideTest", OrderTest.class.getName(), null, ORDER_ID),
            tuple("test", SignupTest.class.getName(), "sends", SIGNUP_ID + "/[method:sends()]"));
  }

  @Test
  void mailsTakenOutsideTestClassesWhileATestRunsMayBeOfEither() {
    activeTests.start(greenMail, SENDS_KEY, sends);

    MailOwner owner = activeTests.ownerOf(greenMail, MailOwner.outsideClass(), null);

    assertThat(owner.phase()).isEqualTo(MailOwner.Phase.AMBIGUOUS);
    assertThat(candidates(owner))
        .extracting(candidate -> candidate.get("phase"), candidate -> candidate.get("testClass"))
        .containsExactly(tuple("outsideClass", null), tuple("test", SignupTest.class.getName()));
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> candidates(MailOwner owner) {
    Map<String, Object> json = new LinkedHashMap<>();
    owner.putInto(json);
    return (List<Map<String, Object>>) json.get("candidates");
  }

  private static MailOwner test(ExtensionContext classContext, String method) throws Exception {
    return MailOwner.test(
        MailOwnerTest.context(
            classContext,
            classContext.getUniqueId() + "/[method:" + method + "()]",
            method + "()",
            SignupTest.class,
            SignupTest.class.getDeclaredMethod(method)));
  }

  // Only its identity counts.
  private static GreenMailOperations greenMail() {
    return (GreenMailOperations)
        Proxy.newProxyInstance(
            ActiveTestsTest.class.getClassLoader(),
            new Class<?>[] {GreenMailOperations.class},
            (proxy, method, arguments) -> {
              throw new UnsupportedOperationException(method.getName());
            });
  }

  static class OrderTest {}

  static class SignupTest {
    void sends() {}

    void resends() {}
  }
}
