package ec.gob.sumak.notification.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class InboxNotificationTest {
  private static final Instant T0 = Instant.parse("2026-12-06T10:00:00Z");
  private static final MessageTemplate TEMPLATE =
      new MessageTemplate(
          UUID.randomUUID(),
          "INCIDENT_STATUS",
          "es",
          1,
          "Incidencia {{status}}",
          "Su incidencia {{code}} cambio a {{status}}.");

  @Test
  void declaredVariablesComeFromTitleAndBodyWithoutDuplicates() {
    assertThat(TEMPLATE.declaredVariables()).containsExactly("status", "code");
  }

  @Test
  void undeclaredVariableIsRejected() {
    assertThatThrownBy(() -> TEMPLATE.requireAllowed(Map.of("phone", "x")))
        .isInstanceOf(IllegalArgumentException.class);
    TEMPLATE.requireAllowed(Map.of("status", "CLOSED"));
  }

  @Test
  void rendersDeclaredVariablesAndTreatsMissingOnesAsEmpty() {
    assertThat(TEMPLATE.renderBody(Map.of("code", "I-1", "status", "CLOSED")))
        .isEqualTo("Su incidencia I-1 cambio a CLOSED.");
    assertThat(TEMPLATE.renderTitle(Map.of())).isEqualTo("Incidencia ");
  }

  @Test
  void renderingNeverInterpretsReplacementSyntaxInValues() {
    assertThat(TEMPLATE.renderTitle(Map.of("status", "$1 \\ {{code}}")))
        .isEqualTo("Incidencia $1 \\ {{code}}");
  }

  @Test
  void newNotificationIsUnreadAtVersionOne() {
    var notification =
        InboxNotification.create(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), TEMPLATE, Map.of(), T0);
    assertThat(notification.isRead()).isFalse();
    assertThat(notification.rowVersion()).isEqualTo(1);
    assertThat(notification.messageType()).isEqualTo("INCIDENT_STATUS");
  }

  @Test
  void markReadIsIdempotentAndKeepsTheFirstInstant() {
    var unread =
        InboxNotification.create(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), TEMPLATE, Map.of(), T0);
    var read = unread.markRead(T0.plusSeconds(5));
    var again = read.markRead(T0.plusSeconds(60));

    assertThat(read.readAt()).isEqualTo(T0.plusSeconds(5));
    assertThat(read.rowVersion()).isEqualTo(2);
    assertThat(again).isSameAs(read);
  }

  @Test
  void ownershipIsCheckedByRecipient() {
    var recipient = UUID.randomUUID();
    var notification =
        InboxNotification.create(
            UUID.randomUUID(), recipient, UUID.randomUUID(), TEMPLATE, Map.of(), T0);
    assertThat(notification.belongsTo(recipient)).isTrue();
    assertThat(notification.belongsTo(UUID.randomUUID())).isFalse();
  }
}
