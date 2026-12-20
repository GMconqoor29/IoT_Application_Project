package com.airsense.alert;

import com.airsense.alert.AlertModels.Notification;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Delivers outbox entries outside any database transaction, retrying with exponential backoff. A
 * row is marked delivered only if its notification version is unchanged, so an escalation that
 * arrives while the earlier message is in flight is still sent.
 */
@Component
public class AlertDispatcher {
  static final int MAX_ATTEMPTS = 8;
  private static final Duration FIRST_RETRY = Duration.ofSeconds(5);
  private static final Duration LONGEST_RETRY = Duration.ofMinutes(5);

  private final Logger log = LoggerFactory.getLogger(AlertDispatcher.class);
  private final AlertRepository repository;
  private final TelegramNotifier notifier;
  private final Clock clock;
  private final ZoneId zone;

  public AlertDispatcher(
      AlertRepository repository,
      TelegramNotifier notifier,
      Clock clock,
      @Value("${airsense.alerts.time-zone:Asia/Ho_Chi_Minh}") String zone) {
    this.repository = repository;
    this.notifier = notifier;
    this.clock = clock;
    this.zone = ZoneId.of(zone);
  }

  @Scheduled(
      initialDelayString = "${airsense.alerts.dispatch-interval-ms:3000}",
      fixedDelayString = "${airsense.alerts.dispatch-interval-ms:3000}")
  public void dispatch() {
    try {
      for (Notification n : repository.due(clock.instant(), 10)) {
        deliver(n);
      }
    } catch (RuntimeException e) {
      log.warn("alert_dispatch_failed type={}", e.getClass().getSimpleName());
    }
  }

  void deliver(Notification n) {
    String text = AlertMessage.format(n, zone);
    if (!notifier.enabled()) {
      // Without a channel the alert is still durable and visible in the dashboard.
      log.info(
          "alert_notification_skipped id={} event={} reason=not_configured", n.id(), n.event());
      repository.abandon(n, n.attempts(), "Notifications are not configured.");
      return;
    }
    try {
      notifier.send(text);
      repository.delivered(n, clock.instant());
      log.info("alert_notification_sent id={} event={}", n.id(), n.event());
    } catch (IOException | RuntimeException e) {
      failed(n, e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      failed(n, e);
    }
  }

  private void failed(Notification n, Exception e) {
    int attempts = n.attempts() + 1;
    String error =
        e instanceof IOException && e.getMessage() != null && e.getMessage().startsWith("Telegram ")
            ? e.getMessage()
            : e.getClass().getSimpleName();
    if (error.length() > 256) {
      error = error.substring(0, 256);
    }
    if (attempts >= MAX_ATTEMPTS) {
      repository.abandon(n, attempts, error);
      log.warn("alert_notification_abandoned id={} attempts={}", n.id(), attempts);
      return;
    }
    repository.retry(n, attempts, clock.instant().plus(backoff(attempts)), error);
    log.warn("alert_notification_retry id={} attempts={} error={}", n.id(), attempts, error);
  }

  static Duration backoff(int attempts) {
    Duration delay = FIRST_RETRY.multipliedBy(1L << Math.min(attempts - 1, 16));
    return delay.compareTo(LONGEST_RETRY) > 0 ? LONGEST_RETRY : delay;
  }
}
