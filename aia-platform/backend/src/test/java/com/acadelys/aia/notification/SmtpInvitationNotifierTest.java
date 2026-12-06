package com.acadelys.aia.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.acadelys.aia.candidate.application.InvitationNotificationPort.InvitationDelivery;
import jakarta.mail.Multipart;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.time.LocalDateTime;
import java.util.Properties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * The SMTP delivery adapter (B3): builds a UTF-8 multipart message with the
 * invitation link and expiry, never logs the link, and swallows upstream
 * failures so the surrounding issuing transaction is never broken.
 */
class SmtpInvitationNotifierTest {

    private static final String FROM = "no-reply@acadelys.local";
    private static final String URL =
            "http://localhost:4200/candidate/invitations/RawToken-Here";

    private JavaMailSender mailSender;
    private SmtpInvitationNotifier notifier;

    @BeforeEach
    void setUp() {
        mailSender = mock(JavaMailSender.class);
        when(mailSender.createMimeMessage())
                .thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        notifier = new SmtpInvitationNotifier(mailSender, mail());
    }

    @Test
    void buildsPersonalizedMessageWithLinkAndExpiry() throws Exception {
        notifier.deliver(delivery("ada@example.com", "Ada Lovelace"));

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        MimeMessage message = captor.getValue();

        assertThat(message.getFrom()[0]).isInstanceOf(InternetAddress.class);
        assertThat(((InternetAddress) message.getFrom()[0]).getAddress()).isEqualTo(FROM);
        assertThat(message.getAllRecipients()[0]).isInstanceOf(InternetAddress.class);
        assertThat(((InternetAddress) message.getAllRecipients()[0]).getAddress())
                .isEqualTo("ada@example.com");
        assertThat(message.getSubject()).contains("Full-Stack Engineer").contains("Acme");

        Object content = message.getContent();
        assertThat(content).isInstanceOf(Multipart.class);
        String body = flatten(content);
        assertThat(body).contains(URL).contains("Ada Lovelace").contains("expires on")
                .contains("href=\"" + URL + "\"");
    }

    @Test
    void omitsOrganizationSegmentWhenMissing() throws Exception {
        notifier.deliver(new InvitationDelivery("ada@example.com", "Ada Lovelace",
                "Full-Stack Engineer", null, URL, LocalDateTime.of(2026, 10, 1, 12, 0),
                "01INV"));

        ArgumentCaptor<MimeMessage> captor = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mailSender).send(captor.capture());
        MimeMessage message = captor.getValue();
        assertThat(message.getSubject()).contains("Full-Stack Engineer").doesNotContain("at");
    }

    /** Flattens nested multiparts so content is comparable regardless of
     * how the mail API nests the text/html alternative. */
    private static String flatten(Object content) throws Exception {
        if (content instanceof String text) {
            return text;
        }
        if (content instanceof Multipart multipart) {
            StringBuilder flattened = new StringBuilder();
            for (int i = 0; i < multipart.getCount(); i++) {
                flattened.append(flatten(multipart.getBodyPart(i).getContent()));
            }
            return flattened.toString();
        }
        return String.valueOf(content);
    }

    @Test
    void upstreamFailureIsLoggedAndDoesNotPropagate() {
        doThrow(new MailSendException("smtp down")).when(mailSender).send(any(MimeMessage.class));

        assertThatCode(() -> notifier.deliver(delivery("ada@example.com", "Ada Lovelace")))
                .doesNotThrowAnyException();
    }

    private static InvitationDelivery delivery(String email, String name) {
        return new InvitationDelivery(email, name, "Full-Stack Engineer", "Acme",
                URL, LocalDateTime.of(2026, 10, 1, 12, 0), "01INV");
    }

    private static MailProperties mail() {
        return new MailProperties(true, FROM, "smtp.example.com", 587,
                "relay-user", "relay-pass", true, true);
    }
}