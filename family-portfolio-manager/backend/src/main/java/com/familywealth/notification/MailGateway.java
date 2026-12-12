package com.familywealth.notification;

import com.familywealth.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.env.Environment;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Outbound email. If SMTP is not configured the message is NOT sent and a warning names the
 * missing configuration (SMTP_HOST etc.). Nothing is silently simulated.
 */
@Component
public class MailGateway {
    private static final Logger log = LoggerFactory.getLogger(MailGateway.class);
    private final ObjectProvider<JavaMailSender> sender;
    private final Environment env;
    private final AppProperties props;

    public MailGateway(ObjectProvider<JavaMailSender> sender, Environment env, AppProperties props) {
        this.sender = sender;
        this.env = env;
        this.props = props;
    }

    public boolean isConfigured() {
        String host = env.getProperty("spring.mail.host");
        return host != null && !host.isBlank() && sender.getIfAvailable() != null;
    }

    /** @return true if handed to the SMTP server */
    public boolean send(String to, String subject, String body) {
        if (!isConfigured()) {
            log.warn("Email NOT sent to {} (subject '{}'): SMTP is not configured. Set SMTP_HOST, SMTP_PORT, SMTP_USERNAME, SMTP_PASSWORD.",
                    mask(to), subject);
            return false;
        }
        try {
            var msg = new SimpleMailMessage();
            msg.setFrom(props.mail().from());
            msg.setTo(to);
            msg.setSubject(subject);
            msg.setText(body);
            sender.getObject().send(msg);
            return true;
        } catch (Exception e) {
            log.error("Email delivery to {} failed: {}", mask(to), e.getMessage());
            return false;
        }
    }

    private static String mask(String email) {
        int at = email.indexOf('@');
        return at <= 1 ? "***" : email.charAt(0) + "***" + email.substring(at);
    }
}
