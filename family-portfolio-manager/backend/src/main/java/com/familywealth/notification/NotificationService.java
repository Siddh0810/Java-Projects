package com.familywealth.notification;

import com.familywealth.auth.entity.User;
import com.familywealth.auth.repository.UserRepository;
import com.familywealth.common.exception.BusinessRuleException;
import com.familywealth.common.exception.NotFoundException;
import com.familywealth.config.AppProperties;
import jakarta.validation.constraints.NotNull;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Notification centre: stores in-app notifications and sends email where the user asked for it.
 * A dedupe key makes every notification idempotent, so a check that runs twice never notifies twice.
 * Channels that are not configured are reported as such; nothing is pretended to be sent.
 */
@Service
public class NotificationService {
    private static final int MAX_LIST = 200;

    private final NotificationRepository repo;
    private final NotificationPreferenceRepository prefs;
    private final UserRepository users;
    private final MailGateway mail;
    private final String frontendUrl;

    public NotificationService(NotificationRepository repo, NotificationPreferenceRepository prefs, UserRepository users, MailGateway mail,
                               AppProperties props) {
        this.repo = repo;
        this.prefs = prefs;
        this.users = users;
        this.mail = mail;
        this.frontendUrl = props.frontendUrl();
    }

    public record NotificationView(Long id, String type, String title, String body, String link, Instant createdAt, Instant readAt, boolean emailed) {}

    public record Inbox(long unread, List<NotificationView> items) {}

    public record PreferenceView(NotificationType type, String label, String description, boolean inApp, boolean email, BigDecimal threshold,
                                 String thresholdUnit, BigDecimal defaultThreshold) {}

    public record PreferenceUpdate(@NotNull NotificationType type, boolean inApp, boolean email, BigDecimal threshold) {}

    public record ChannelView(String channel, boolean available, String detail) {}

    public record Settings(List<PreferenceView> preferences, List<ChannelView> channels) {}

    public enum Outcome { CREATED, DUPLICATE, OFF }

    /** The user's setting for a type, or the type's default when they never changed it. */
    @Transactional(readOnly = true)
    public PreferenceView preference(Long userId, NotificationType type) {
        NotificationPreference p = prefs.findByUserIdAndType(userId, type).orElseGet(() -> new NotificationPreference(userId, type));
        return view(p);
    }

    /**
     * Delivers a notification according to the user's preferences. Returns OFF when every channel is
     * switched off for this type, DUPLICATE when the dedupe key was already used.
     */
    @Transactional
    public Outcome notify(Long userId, NotificationType type, String title, String body, String link, String dedupeKey) {
        PreferenceView p = preference(userId, type);
        if (!p.inApp() && !p.email()) return Outcome.OFF;
        if (dedupeKey != null && repo.existsByUserIdAndDedupeKey(userId, dedupeKey)) return Outcome.DUPLICATE;
        Notification n = new Notification(userId, type.name(), cut(title, 200), cut(body, 1000), link, dedupeKey);
        if (!p.inApp()) n.hide();
        repo.save(n);
        if (p.email()) {
            users.findById(userId).filter(User::isEnabled).ifPresent(u -> {
                String text = (body == null ? "" : body + "\n\n") + (link == null ? "" : "Open: " + frontendUrl + link + "\n\n")
                        + "You can change which notifications you get under Notifications → Settings.";
                if (mail.send(u.getEmail(), "Family Wealth: " + title, text)) n.emailed();
            });
        }
        return Outcome.CREATED;
    }

    @Transactional(readOnly = true)
    public Inbox inbox(Long userId, int limit, String type) {
        PageRequest page = PageRequest.of(0, Math.clamp(limit, 1, MAX_LIST));
        List<Notification> list = type == null || type.isBlank()
                ? repo.findByUserIdAndHiddenFalseOrderByCreatedAtDescIdDesc(userId, page)
                : repo.findByUserIdAndHiddenFalseAndTypeOrderByCreatedAtDescIdDesc(userId, type, page);
        return new Inbox(repo.countByUserIdAndReadAtIsNullAndHiddenFalse(userId), list.stream().map(NotificationService::view).toList());
    }

    @Transactional
    public void markRead(Long userId, Long id) {
        Notification n = repo.findById(id).filter(x -> x.getUserId().equals(userId)).orElseThrow(() -> new NotFoundException("Notification", id));
        n.markRead();
    }

    @Transactional
    public int markAllRead(Long userId) {
        return repo.markAllRead(userId, Instant.now());
    }

    // ================================================================== settings

    @Transactional(readOnly = true)
    public Settings settings(Long userId, boolean admin) {
        Map<NotificationType, NotificationPreference> saved = new EnumMap<>(NotificationType.class);
        prefs.findByUserId(userId).forEach(p -> saved.put(p.getType(), p));
        List<PreferenceView> list = Arrays.stream(NotificationType.values()).filter(t -> admin || !t.adminOnly)
                .map(t -> view(saved.getOrDefault(t, new NotificationPreference(userId, t)))).toList();
        return new Settings(list, channels());
    }

    @Transactional
    public Settings updateSettings(Long userId, boolean admin, List<PreferenceUpdate> updates) {
        for (PreferenceUpdate u : updates) {
            if (u == null || u.type() == null) throw new BusinessRuleException("NOTIFICATION_TYPE", "Each setting needs a notification type");
            if (u.type().adminOnly && !admin) throw new BusinessRuleException("NOTIFICATION_ADMIN_ONLY", u.type().label + " is for administrators");
            if (u.email() && !mail.isConfigured()) {
                throw new BusinessRuleException("EMAIL_NOT_CONFIGURED", "Email is not set up on this server (SMTP_HOST, SMTP_PORT, SMTP_USERNAME, SMTP_PASSWORD), so it cannot be switched on");
            }
            BigDecimal threshold = null;
            if (u.type().thresholdUnit != null) {
                threshold = u.threshold() == null ? u.type().defaultThreshold : u.threshold();
                BigDecimal max = "days".equals(u.type().thresholdUnit) ? BigDecimal.valueOf(30)
                        : "₹".equals(u.type().thresholdUnit) ? BigDecimal.valueOf(125000) : BigDecimal.valueOf(100);
                if (threshold.signum() <= 0 || threshold.compareTo(max) > 0) {
                    throw new BusinessRuleException("NOTIFICATION_THRESHOLD", u.type().label + ": enter a value above 0 and at most " + max + " " + u.type().thresholdUnit);
                }
                if ("days".equals(u.type().thresholdUnit) && threshold.stripTrailingZeros().scale() > 0) {
                    throw new BusinessRuleException("NOTIFICATION_THRESHOLD", u.type().label + ": enter whole days");
                }
            }
            NotificationPreference p = prefs.findByUserIdAndType(userId, u.type()).orElseGet(() -> new NotificationPreference(userId, u.type()));
            p.set(u.inApp(), u.email(), threshold);
            prefs.save(p);
        }
        return settings(userId, admin);
    }

    public List<ChannelView> channels() {
        return List.of(
                new ChannelView("IN_APP", true, "Shown under the bell at the top of every page."),
                mail.isConfigured()
                        ? new ChannelView("EMAIL", true, "Sent to the email address you sign in with.")
                        : new ChannelView("EMAIL", false, "Not set up on this server. An administrator must set SMTP_HOST, SMTP_PORT, SMTP_USERNAME and SMTP_PASSWORD."),
                new ChannelView("WHATSAPP", false, "Not available: it needs an approved WhatsApp Business API provider and its credentials, which are not configured."));
    }

    private static PreferenceView view(NotificationPreference p) {
        NotificationType t = p.getType();
        return new PreferenceView(t, t.label, t.description, p.isInApp(), p.isEmail(), t.thresholdUnit == null ? null : p.getThreshold(),
                t.thresholdUnit, t.defaultThreshold);
    }

    private static NotificationView view(Notification n) {
        return new NotificationView(n.getId(), n.getType(), n.getTitle(), n.getBody(), n.getLink(), n.getCreatedAt(), n.getReadAt(), n.getEmailedAt() != null);
    }

    private static String cut(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
