package ec.gob.sumak.identity.infrastructure.grpc;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.protobuf.Descriptors.EnumValueDescriptor;
import com.google.protobuf.ProtocolMessageEnum;
import ec.gob.sumak.contracts.auth.v1.IdentityServiceGrpc;
import ec.gob.sumak.contracts.auth.v1.InstitutionalUserStatus;
import ec.gob.sumak.identity.domain.AccountStatus;
import ec.gob.sumak.identity.domain.InstitutionalRole;
import io.grpc.MethodDescriptor;
import io.grpc.stub.StreamObserver;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** SCRUM-73: the gRPC adapter and the domain enums cover the Protobuf contract. */
class IdentityGrpcContractTest {

  @Test
  void everyContractRpcIsOverriddenByTheService() {
    var rpcs =
        IdentityServiceGrpc.getServiceDescriptor().getMethods().stream()
            .map(MethodDescriptor::getBareMethodName)
            .map(name -> Character.toLowerCase(name.charAt(0)) + name.substring(1))
            .toList();

    var overridden =
        Arrays.stream(IdentityGrpcService.class.getDeclaredMethods())
            .filter(method -> Modifier.isPublic(method.getModifiers()))
            .filter(method -> method.getParameterCount() == 2)
            .filter(method -> method.getParameterTypes()[1] == StreamObserver.class)
            .map(method -> method.getName())
            .toList();

    assertThat(rpcs).isNotEmpty();
    assertThat(overridden).containsExactlyInAnyOrderElementsOf(rpcs);
  }

  @Test
  void institutionalRolesMatchTheDomain() {
    assertThat(
            contractNames(
                ec.gob.sumak.contracts.auth.v1.InstitutionalRole.INSTITUTIONAL_ROLE_UNSPECIFIED,
                "INSTITUTIONAL_ROLE_"))
        .containsExactlyInAnyOrderElementsOf(names(InstitutionalRole.values()));
  }

  @Test
  void institutionalUserStatusesMatchTheDomain() {
    assertThat(
            contractNames(
                InstitutionalUserStatus.INSTITUTIONAL_USER_STATUS_UNSPECIFIED,
                "INSTITUTIONAL_USER_STATUS_"))
        .containsExactlyInAnyOrderElementsOf(names(AccountStatus.values()));
  }

  /** Contract values without their prefix; only the zero value {@code UNSPECIFIED} is left out. */
  private static List<String> contractNames(ProtocolMessageEnum unspecified, String prefix) {
    return unspecified.getDescriptorForType().getValues().stream()
        .filter(value -> value.getNumber() != unspecified.getNumber())
        .map(EnumValueDescriptor::getName)
        .peek(name -> assertThat(name).startsWith(prefix))
        .map(name -> name.substring(prefix.length()))
        .toList();
  }

  private static List<String> names(Enum<?>[] values) {
    return Arrays.stream(values).map(Enum::name).toList();
  }
}
