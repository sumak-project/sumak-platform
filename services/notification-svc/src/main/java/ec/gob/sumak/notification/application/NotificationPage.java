package ec.gob.sumak.notification.application;

import ec.gob.sumak.notification.application.port.InboxStore;
import java.time.Instant;
import java.util.List;

/** One page of the inbox plus the unread total; {@code nextCursor} is empty on the last page. */
public record NotificationPage(
    List<InboxStore.Entry> entries, long unreadCount, String nextCursor, Instant asOf) {}
