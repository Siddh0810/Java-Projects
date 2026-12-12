package com.familywealth.notification;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import java.time.Instant;
import java.util.List;

public interface NotificationRepository extends JpaRepository<Notification, Long> {
    List<Notification> findByUserIdAndHiddenFalseOrderByCreatedAtDescIdDesc(Long userId, Pageable page);
    List<Notification> findByUserIdAndHiddenFalseAndTypeOrderByCreatedAtDescIdDesc(Long userId, String type, Pageable page);
    long countByUserIdAndReadAtIsNullAndHiddenFalse(Long userId);
    boolean existsByUserIdAndDedupeKey(Long userId, String dedupeKey);

    @Modifying
    @Query("update Notification n set n.readAt = ?2 where n.userId = ?1 and n.readAt is null and n.hidden = false")
    int markAllRead(Long userId, Instant at);
}
