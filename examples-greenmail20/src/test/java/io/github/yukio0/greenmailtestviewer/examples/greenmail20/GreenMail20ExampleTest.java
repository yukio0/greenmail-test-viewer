package io.github.yukio0.greenmailtestviewer.examples.greenmail20;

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
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

// GreenMail 2.0.x, which uses Jakarta Mail 2.0. The extension is used as with GreenMail 2.1.x.
@GreenMailTestViewer
class GreenMail20ExampleTest {

  @RegisterExtension
  static final GreenMailExtension greenMail =
      new GreenMailExtension(ServerSetupTest.SMTP.dynamicPort());

  @Test
  void sendsWelcomeMail() {
    GreenMailUtil.sendTextEmail(
        "alice@example.com",
        "no-reply@example.com",
        "Welcome, Alice",
        "Thank you for signing up.",
        greenMail.getSmtp().getServerSetup());

    assertThat(greenMail.getReceivedMessages()).hasSize(1);
  }

  @Test
  void sendsHtmlMailWithAttachment() throws MessagingException {
    MimeMessage message = newMessage("bob@example.com", "Your invoice");
    MimeBodyPart text = new MimeBodyPart();
    text.setText("Your invoice for May is attached.", "UTF-8");
    MimeBodyPart html = new MimeBodyPart();
    html.setContent("<p>Your invoice for <b>May</b> is attached.</p>", "text/html; charset=UTF-8");
    MimeBodyPart body = new MimeBodyPart();
    body.setContent(new MimeMultipart("alternative", text, html));
    MimeBodyPart invoice = new MimeBodyPart();
    invoice.setDataHandler(
        new DataHandler(
            new ByteArrayDataSource(
                "item,price\npen,100\n".getBytes(StandardCharsets.UTF_8), "text/csv")));
    invoice.setFileName("invoice.csv");
    invoice.setDisposition(MimeBodyPart.ATTACHMENT);
    message.setContent(new MimeMultipart(body, invoice));

    Transport.send(message);

    assertThat(greenMail.getReceivedMessages()).hasSize(1);
  }

  @Test
  void sendsJapaneseMailToSeveralRecipients()
      throws MessagingException, UnsupportedEncodingException {
    MimeMessage message = newMessage("hanako@example.com", "ご注文ありがとうございます");
    message.setFrom(new InternetAddress("no-reply@example.com", "サンプル商店", "UTF-8"));
    message.addRecipient(RecipientType.CC, new InternetAddress("shop@example.com"));
    message.addRecipient(RecipientType.BCC, new InternetAddress("audit@example.com"));
    message.setText("山田花子 様\n\nご注文を承りました。発送まで今しばらくお待ちください。", "UTF-8");

    Transport.send(message);

    assertThat(greenMail.getReceivedMessages()).hasSize(3);
  }

  private static MimeMessage newMessage(String to, String subject) throws MessagingException {
    MimeMessage message =
        new MimeMessage(GreenMailUtil.getSession(greenMail.getSmtp().getServerSetup()));
    message.setFrom(new InternetAddress("no-reply@example.com"));
    message.setRecipient(RecipientType.TO, new InternetAddress(to));
    message.setSubject(subject, "UTF-8");
    return message;
  }
}
