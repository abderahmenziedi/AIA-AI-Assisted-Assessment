package com.acadelys.aia.notification;

import com.acadelys.aia.liveinterview.application.LiveRoomLinkNotifier;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Component;

import java.time.format.DateTimeFormatter;

/**
 * SMTP delivery of the candidate's live-room link, used when mail is enabled.
 *
 * <p>Failures are logged without the link and never fail the lobby transition: the
 * recruiter can still start the interview and tell the candidate directly.</p>
 */
@Component
@ConditionalOnProperty(prefix = "aia.mail", name = "enabled", havingValue = "true")
public class SmtpLiveRoomLinkNotifier implements LiveRoomLinkNotifier {

    private static final Logger log = LoggerFactory.getLogger(SmtpLiveRoomLinkNotifier.class);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");

    private final JavaMailSender mailSender;
    private final MailProperties mailProperties;

    public SmtpLiveRoomLinkNotifier(JavaMailSender mailSender, MailProperties mailProperties) {
        this.mailSender = mailSender;
        this.mailProperties = mailProperties;
    }

    @Override
    public void notifyLobbyOpen(Notice notice) {
        try {
            MimeMessage message = mailSender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
            helper.setFrom(mailProperties.from());
            helper.setTo(notice.candidateEmail());
            helper.setSubject("Votre entretien en direct est ouvert");
            helper.setText(plainText(notice), htmlText(notice));
            mailSender.send(message);
            log.info("Live room link mailed to {}.", maskEmail(notice.candidateEmail()));
        } catch (MessagingException | MailException exception) {
            log.error("Failed to mail the live room link to {}: {}",
                    maskEmail(notice.candidateEmail()), exception.getMessage());
        }
    }

    static String plainText(Notice notice) {
        return "Bonjour " + notice.candidateName() + ",\n\n"
                + "Votre recruteur a ouvert la salle de votre entretien en direct (durée "
                + notice.durationMinutes() + " minutes).\n"
                + "Rejoignez la salle avec ce lien, valable jusqu'au "
                + notice.linkExpiresAt().format(WHEN) + " :\n"
                + notice.roomUrl() + "\n\n"
                + "Ce lien est personnel : ne le transmettez à personne.\n";
    }

    static String htmlText(Notice notice) {
        return "<p>Bonjour " + escape(notice.candidateName()) + ",</p>"
                + "<p>Votre recruteur a ouvert la salle de votre entretien en direct (durée "
                + notice.durationMinutes() + " minutes).</p>"
                + "<p><a href=\"" + escape(notice.roomUrl()) + "\">Rejoindre la salle</a>"
                + " (valable jusqu'au " + notice.linkExpiresAt().format(WHEN) + ").</p>"
                + "<p>Ce lien est personnel : ne le transmettez à personne.</p>";
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***";
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
