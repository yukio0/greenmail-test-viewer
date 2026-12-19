package io.github.yukio0.greenmailtestviewer.examples.greenmail21;

import static org.assertj.core.api.Assertions.assertThat;

import com.icegreen.greenmail.junit5.GreenMailExtension;
import com.icegreen.greenmail.util.GreenMailUtil;
import com.icegreen.greenmail.util.ServerSetupTest;
import io.github.yukio0.greenmailtestviewer.jupiter.GreenMailTestViewer;
import jakarta.activation.DataHandler;
import jakarta.mail.Message.RecipientType;
import jakarta.mail.MessagingException;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;
import java.io.IOException;
import java.io.InputStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInfo;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * Sends emails whose contents change in every run, so that the Diff tab of the viewer has
 * differences to show. Each test sends the same kind of email every time, with other names,
 * addresses, amounts and attachments in it, and each one shows another kind of difference.
 *
 * <p>Run it twice or more with {@code ./gradlew :examples-greenmail21:diffExamples}, and compare
 * the emails of the runs. {@code -PdiffSeed=<seed>} sends the same contents as the run that wrote
 * that seed.
 */
@GreenMailTestViewer
@Tag("diff-example")
class DiffExampleTest {

  private static final String SEED_PROPERTY = "greenmail.testviewer.examples.diff.seed";

  private static final long SEED = seed();

  private static final List<String> FIRST_NAMES =
      List.of(
          "Aiko", "Ben", "Chloe", "Daniel", "Emma", "Felix", "Grace", "Hiro", "Isla", "Jack",
          "Kana", "Liam", "Mia", "Noah", "Olivia", "Ren");

  private static final List<String> LAST_NAMES =
      List.of(
          "Brown", "Clark", "Davis", "Evans", "Garcia", "Hill", "Ito", "Jones", "Kato", "Lee",
          "Miller", "Sato", "Smith", "Tanaka", "Wilson");

  private static final List<String> DOMAINS =
      List.of("example.com", "example.org", "example.net", "mail.example.jp");

  private static final List<Product> PRODUCTS =
      List.of(
          new Product("Notebook", 450),
          new Product("Ballpoint pen", 120),
          new Product("Desk lamp", 3980),
          new Product("Coffee mug", 1200),
          new Product("Backpack", 6800),
          new Product("USB cable", 980),
          new Product("Water bottle", 1500),
          new Product("Sticky notes", 300));

  // Kanji with their readings, for the Japanese email and its address.
  private static final List<String[]> JAPANESE_FAMILY_NAMES =
      List.of(
          new String[] {"佐藤", "sato"},
          new String[] {"鈴木", "suzuki"},
          new String[] {"高橋", "takahashi"},
          new String[] {"田中", "tanaka"},
          new String[] {"伊藤", "ito"},
          new String[] {"渡辺", "watanabe"});

  private static final List<String[]> JAPANESE_GIVEN_NAMES =
      List.of(
          new String[] {"花子", "hanako"},
          new String[] {"太郎", "taro"},
          new String[] {"陽菜", "hina"},
          new String[] {"蓮", "ren"},
          new String[] {"結衣", "yui"},
          new String[] {"大翔", "hiroto"});

  private static final List<String> CLAUSES =
      List.of(
          "The service is provided as it is, without any warranty.",
          "You are responsible for keeping your password secret.",
          "We may change these terms after telling you by email.",
          "Payments are due at the end of each month.",
          "You can close your account at any time.",
          "We keep your data only as long as the service needs it.",
          "Refunds are made to the card that paid.",
          "Notices are sent to the email address of your account.",
          "Content that you upload stays yours.",
          "These terms are governed by the laws of Japan.");

  @RegisterExtension
  static final GreenMailExtension greenMail =
      new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort());

  private Random random;

  @BeforeAll
  static void showSeed() {
    System.err.printf(
        "Diff examples seed: %d. -PdiffSeed=%d sends the same contents again.%n", SEED, SEED);
  }

  // Each test has its own values, which do not depend on the tests that run before it. The test
  // methods take no TestInfo, which would be part of their names in the viewer.
  @BeforeEach
  void newRandom(TestInfo test) {
    random = new Random(SEED * 31 + test.getTestMethod().orElseThrow().getName().hashCode());
  }

  // Order lines, the shipping and a gift note come and go, in the text and the HTML.
  @Test
  void sendsOrderConfirmation() throws Exception {
    String first = pick(random, FIRST_NAMES);
    String last = pick(random, LAST_NAMES);
    String number = "A" + (10000 + random.nextInt(90000));
    List<Product> products = shuffled(random, PRODUCTS).subList(0, 1 + random.nextInt(5));
    boolean express = random.nextBoolean();
    boolean gift = random.nextInt(3) == 0;

    StringBuilder text =
        new StringBuilder()
            .append("Hello ")
            .append(first)
            .append(",\n\nThank you for your order ")
            .append(number)
            .append(".\n\n");
    StringBuilder rows = new StringBuilder();
    int total = 0;
    for (Product product : products) {
      int quantity = 1 + random.nextInt(3);
      int amount = quantity * product.price();
      total += amount;
      text.append(
          String.format(Locale.ROOT, "  %d x %s: %s JPY\n", quantity, product.name(), yen(amount)));
      rows.append(
          String.format(
              Locale.ROOT,
              "<tr><td>%s</td><td>%d</td><td>%s JPY</td></tr>",
              product.name(),
              quantity,
              yen(amount)));
    }
    int shipping = express ? 800 : 500;
    total += shipping;
    String method = express ? "Express" : "Standard";
    text.append("Shipping (")
        .append(method)
        .append("): ")
        .append(yen(shipping))
        .append(" JPY\nTotal: ")
        .append(yen(total))
        .append(" JPY\n\n");
    if (gift) {
      text.append("Your order is wrapped as a gift.\n\n");
    }
    text.append("We will send another email when your order ships.\n");
    String html =
        "<h1>Thank you for your order</h1>"
            + "<p>Hello "
            + first
            + ",</p>"
            + "<p>Order <b>"
            + number
            + "</b></p>"
            + "<table><tr><th>Item</th><th>Quantity</th><th>Amount</th></tr>"
            + rows
            + "<tr><td colspan=\"2\">Shipping ("
            + method
            + ")</td><td>"
            + yen(shipping)
            + " JPY</td></tr>"
            + "<tr><td colspan=\"2\">Total</td><td><b>"
            + yen(total)
            + " JPY</b></td></tr></table>"
            + (gift ? "<p>Your order is wrapped as a gift.</p>" : "")
            + "<p>We will send another email when your order ships.</p>";

    MimeMessage message = newMessage("Your order " + number);
    message.setRecipient(RecipientType.TO, address(random, first, last));
    message.setContent(alternative(text.toString(), html));
    Transport.send(message);

    assertThat(greenMail.getReceivedMessages()).hasSize(1);
  }

  // The sender's name, and how many people get the email and in which field.
  @Test
  void sendsToRandomRecipients() throws Exception {
    Iterator<String> names = shuffled(random, FIRST_NAMES).iterator();
    InternetAddress[] to = addresses(random, names, 1 + random.nextInt(3));
    InternetAddress[] cc = addresses(random, names, random.nextInt(3));
    InternetAddress[] bcc = addresses(random, names, random.nextInt(3));
    InternetAddress[] replyTo = addresses(random, names, random.nextInt(2));

    MimeMessage message = newMessage("Team meeting on Friday");
    message.setFrom(
        new InternetAddress(
            "team@example.com",
            pick(random, List.of("Team", "Project office", "Sales team")),
            "UTF-8"));
    message.setRecipients(RecipientType.TO, to);
    message.setRecipients(RecipientType.CC, cc.length > 0 ? cc : null);
    message.setRecipients(RecipientType.BCC, bcc.length > 0 ? bcc : null);
    message.setReplyTo(replyTo.length > 0 ? replyTo : null);
    message.setText(
        String.format(
            Locale.ROOT,
            "The team meets on Friday at %d:00 in room %s.\n",
            9 + random.nextInt(9),
            pick(random, List.of("A", "B", "C", "201", "305"))),
        "UTF-8");
    Transport.send(message);

    // A copy for each recipient.
    assertThat(greenMail.getReceivedMessages()).hasSize(to.length + cc.length + bcc.length);
  }

  // Which files are attached, their names and sizes, and an inline image now and then.
  @Test
  void sendsRandomAttachments() throws Exception {
    List<MimeBodyPart> files = new ArrayList<>();
    for (String kind : shuffled(random, List.of("csv", "pdf", "txt", "png"))) {
      if (random.nextBoolean()) {
        files.add(file(random, kind));
      }
    }
    boolean inlineLogo = random.nextInt(3) == 0;

    String text =
        files.isEmpty()
            ? "There are no files this time."
            : files.size() == 1
                ? "Please find the attached file."
                : "Please find the " + files.size() + " attached files.";
    MimeBodyPart body = new MimeBodyPart();
    if (inlineLogo) {
      MimeBodyPart html = new MimeBodyPart();
      html.setContent(
          "<p><img src=\"cid:logo@example.com\" alt=\"Logo\"></p><p>" + text + "</p>",
          "text/html; charset=UTF-8");
      MimeBodyPart logo = new MimeBodyPart();
      logo.setDataHandler(new DataHandler(new ByteArrayDataSource(logo(), "image/png")));
      logo.setContentID("<logo@example.com>");
      logo.setDisposition(MimeBodyPart.INLINE);
      logo.setFileName("logo.png");
      body.setContent(new MimeMultipart("related", html, logo));
    } else {
      body.setText(text, "UTF-8");
    }
    MimeMultipart mixed = new MimeMultipart(body);
    for (MimeBodyPart file : files) {
      mixed.addBodyPart(file);
    }

    MimeMessage message = newMessage("Documents for your account");
    message.setRecipient(RecipientType.TO, new InternetAddress("documents@example.com"));
    message.setContent(mixed);
    Transport.send(message);

    assertThat(greenMail.getReceivedMessages()).hasSize(1);
  }

  // Wide characters in the subject, the sender's name and the text.
  @Test
  void sendsJapaneseMail() throws Exception {
    String[] family = pick(random, JAPANESE_FAMILY_NAMES);
    String[] given = pick(random, JAPANESE_GIVEN_NAMES);
    String number = String.valueOf(100000 + random.nextInt(900000));
    String text =
        String.format(
            Locale.ROOT,
            "%s %s 様\n\n"
                + "このたびはご注文いただき、ありがとうございます。\n"
                + "ご注文番号：%s\n"
                + "お支払い金額：%s円\n"
                + "お届け予定日：%d月%d日\n\n"
                + "またのご利用をお待ちしております。\n"
                + "%s\n",
            family[0],
            given[0],
            number,
            yen((1 + random.nextInt(100)) * 100),
            1 + random.nextInt(12),
            1 + random.nextInt(28),
            pick(random, List.of("サンプル商店", "サンプル商店 カスタマーサポート")));

    MimeMessage message = newMessage(null);
    message.setFrom(new InternetAddress("no-reply@example.com", "サンプル商店", "UTF-8"));
    message.setRecipient(
        RecipientType.TO,
        new InternetAddress(
            given[1] + "." + family[1] + "@" + pick(random, DOMAINS),
            family[0] + " " + given[0],
            "UTF-8"));
    message.setSubject("ご注文ありがとうございます（注文番号 " + number + "）", "UTF-8");
    message.setText(text, "UTF-8");
    Transport.send(message);

    assertThat(greenMail.getReceivedMessages()).hasSize(1);
  }

  // One or two lines change in 100, so that the unchanged ones are folded.
  @Test
  void sendsLongTermsWithOneChange() throws Exception {
    List<String> lines = new ArrayList<>();
    lines.add("Dear customer,");
    lines.add("");
    lines.add("Our terms of service have changed. These are the new terms.");
    lines.add("");
    for (int i = 1; i <= 100; i++) {
      lines.add("Article " + i + ". " + CLAUSES.get((i * 7) % CLAUSES.size()));
    }
    int changes = 1 + random.nextInt(2);
    for (int i = 0; i < changes; i++) {
      int article = 1 + random.nextInt(100);
      lines.set(
          3 + article,
          "Article "
              + article
              + ". Requests are answered within "
              + (2 + random.nextInt(29))
              + " days.");
    }

    MimeMessage message = newMessage("Our terms of service have changed");
    message.setRecipient(RecipientType.TO, new InternetAddress("customer@example.com"));
    message.setText(String.join("\n", lines) + "\n", "UTF-8");
    Transport.send(message);

    assertThat(greenMail.getReceivedMessages()).hasSize(1);
  }

  // Which of the mails the test sends, and in which order, so that the mail suggested to compare
  // with is the one with the same subject, wherever it is.
  @Test
  void sendsSeveralMails() throws Exception {
    String first = pick(random, FIRST_NAMES);
    InternetAddress member = address(random, first, pick(random, LAST_NAMES));
    List<String> subjects =
        shuffled(
                random,
                List.of(
                    "Welcome to the club",
                    "Please verify your email",
                    "Your first tip",
                    "Your weekly summary"))
            .subList(0, 2 + random.nextInt(3));

    for (String subject : subjects) {
      String line =
          switch (subject) {
            case "Welcome to the club" ->
                "Your member number is " + (1000 + random.nextInt(9000)) + ".";
            case "Please verify your email" ->
                "Your code is " + (100000 + random.nextInt(900000)) + ".";
            case "Your first tip" ->
                "Tip " + (1 + random.nextInt(20)) + ": " + pick(random, CLAUSES);
            default ->
                "You read "
                    + random.nextInt(30)
                    + " articles and wrote "
                    + random.nextInt(10)
                    + " comments this week.";
          };
      MimeMessage message = newMessage(subject);
      message.setRecipient(RecipientType.TO, member);
      message.setText("Hello " + first + ",\n\n" + line + "\n", "UTF-8");
      Transport.send(message);
    }

    assertThat(greenMail.getReceivedMessages()).hasSize(subjects.size());
  }

  // Headers that come and go, and their values.
  @Test
  void sendsCustomHeaders() throws Exception {
    MimeMessage message = newMessage("Spring sale");
    message.setRecipient(RecipientType.TO, new InternetAddress("subscriber@example.com"));
    message.setHeader("X-Campaign-Id", "spring-sale-" + (1000 + random.nextInt(9000)));
    message.setHeader(
        "X-Mailer", "Example Mailer " + (1 + random.nextInt(3)) + "." + random.nextInt(10));
    if (random.nextBoolean()) {
      message.setHeader("X-Priority", String.valueOf(1 + random.nextInt(5)));
    }
    if (random.nextBoolean()) {
      message.setHeader(
          "List-Unsubscribe",
          "<https://example.com/unsubscribe/" + Long.toHexString(random.nextLong()) + ">");
    }
    message.setText("Everything is 20% off until Sunday.\n", "UTF-8");
    Transport.send(message);

    assertThat(greenMail.getReceivedMessages()).hasSize(1);
  }

  // Only the headers that change every time differ: the date, the ID and the MIME boundary.
  @Test
  void sendsTheSameMail() throws Exception {
    MimeMessage message = newMessage("Monthly statement");
    message.setRecipient(RecipientType.TO, new InternetAddress("member@example.com"));
    message.setContent(
        alternative(
            "Your monthly statement is ready.\n",
            "<p>Your monthly statement is <b>ready</b>.</p>"));
    Transport.send(message);

    assertThat(greenMail.getReceivedMessages()).hasSize(1);
  }

  private static long seed() {
    String given = System.getProperty(SEED_PROPERTY, "");
    return given.isBlank()
        ? ThreadLocalRandom.current().nextLong(1_000_000_000L)
        : Long.parseLong(given.trim());
  }

  private static <T> T pick(Random random, List<T> values) {
    return values.get(random.nextInt(values.size()));
  }

  private static <T> List<T> shuffled(Random random, List<T> values) {
    List<T> copy = new ArrayList<>(values);
    Collections.shuffle(copy, random);
    return copy;
  }

  private static String yen(int amount) {
    return String.format(Locale.ROOT, "%,d", amount);
  }

  private static InternetAddress address(Random random, String first, String last)
      throws UnsupportedEncodingException {
    return new InternetAddress(
        first.toLowerCase(Locale.ROOT)
            + "."
            + last.toLowerCase(Locale.ROOT)
            + "@"
            + pick(random, DOMAINS),
        first + " " + last,
        "UTF-8");
  }

  // People with other first names, so that no one is in two fields.
  private static InternetAddress[] addresses(Random random, Iterator<String> names, int count)
      throws UnsupportedEncodingException {
    InternetAddress[] addresses = new InternetAddress[count];
    for (int i = 0; i < count; i++) {
      addresses[i] = address(random, names.next(), pick(random, LAST_NAMES));
    }
    return addresses;
  }

  private static MimeMessage newMessage(String subject) throws MessagingException {
    MimeMessage message =
        new MimeMessage(GreenMailUtil.getSession(greenMail.getSmtp().getServerSetup()));
    message.setFrom(new InternetAddress("no-reply@example.com"));
    if (subject != null) {
      message.setSubject(subject, "UTF-8");
    }
    return message;
  }

  private static MimeMultipart alternative(String text, String html) throws MessagingException {
    MimeBodyPart textPart = new MimeBodyPart();
    textPart.setText(text, "UTF-8");
    MimeBodyPart htmlPart = new MimeBodyPart();
    htmlPart.setContent(html, "text/html; charset=UTF-8");
    return new MimeMultipart("alternative", textPart, htmlPart);
  }

  private static MimeBodyPart file(Random random, String kind)
      throws MessagingException, IOException {
    String fileName;
    String contentType;
    byte[] content;
    switch (kind) {
      case "csv":
        {
          StringBuilder csv = new StringBuilder("date,item,amount\n");
          int rows = 1 + random.nextInt(20);
          for (int i = 1; i <= rows; i++) {
            Product product = pick(random, PRODUCTS);
            csv.append(
                String.format(
                    Locale.ROOT,
                    "2026-%02d-%02d,%s,%d\n",
                    1 + random.nextInt(12),
                    1 + random.nextInt(28),
                    product.name(),
                    product.price()));
          }
          fileName = String.format(Locale.ROOT, "report-2026-%02d.csv", 1 + random.nextInt(12));
          contentType = "text/csv";
          content = csv.toString().getBytes(StandardCharsets.UTF_8);
          break;
        }
      case "pdf":
        {
          // Not a real PDF, only bytes of another size every time.
          content = new byte[1024 + random.nextInt(64 * 1024)];
          random.nextBytes(content);
          byte[] header = "%PDF-1.4\n".getBytes(StandardCharsets.US_ASCII);
          System.arraycopy(header, 0, content, 0, header.length);
          fileName = "invoice-" + (1000 + random.nextInt(9000)) + ".pdf";
          contentType = "application/pdf";
          break;
        }
      case "txt":
        {
          StringBuilder notes = new StringBuilder();
          int lines = 1 + random.nextInt(10);
          for (int i = 0; i < lines; i++) {
            notes.append(pick(random, CLAUSES)).append('\n');
          }
          fileName = pick(random, List.of("notes.txt", "readme.txt", "memo.txt"));
          contentType = "text/plain";
          content = notes.toString().getBytes(StandardCharsets.UTF_8);
          break;
        }
      default:
        fileName = "photo-" + (1 + random.nextInt(99)) + ".png";
        contentType = "image/png";
        content = logo();
    }
    MimeBodyPart part = new MimeBodyPart();
    part.setDataHandler(new DataHandler(new ByteArrayDataSource(content, contentType)));
    part.setFileName(fileName);
    part.setDisposition(MimeBodyPart.ATTACHMENT);
    return part;
  }

  private static byte[] logo() throws IOException {
    try (InputStream logo = DiffExampleTest.class.getResourceAsStream("logo.png")) {
      return logo.readAllBytes();
    }
  }

  private record Product(String name, int price) {}
}
