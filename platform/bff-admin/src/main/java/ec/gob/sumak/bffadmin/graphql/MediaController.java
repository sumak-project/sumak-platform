package ec.gob.sumak.bffadmin.graphql;

import ec.gob.sumak.bffadmin.backend.CallContext;
import ec.gob.sumak.bffadmin.citizen.MediaBackend;
import ec.gob.sumak.bffadmin.graphql.MediaRequests.ConfirmMediaUploadInput;
import ec.gob.sumak.bffadmin.graphql.MediaRequests.CreateUploadIntentInput;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.stereotype.Controller;
import reactor.core.publisher.Mono;

/**
 * Citizen media upload operations. A rejected caller fails before its arguments are mapped and
 * never reaches a backend. Upload targets, signed headers and digests are never logged here.
 */
@Controller
class MediaController {
  private final MediaBackend media;

  MediaController(MediaBackend media) {
    this.media = media;
  }

  @MutationMapping
  Mono<MediaViews.UploadIntent> createUploadIntent(
      @Argument CreateUploadIntentInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> MediaRequests.create(input))
        .flatMap(request -> media.createUploadIntent(caller, request))
        .map(MediaViews::intent);
  }

  @MutationMapping
  Mono<MediaViews.MediaUploadConfirmation> confirmMediaUpload(
      @Argument ConfirmMediaUploadInput input,
      @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> MediaRequests.confirm(input))
        .flatMap(request -> media.confirmMediaUpload(caller, request))
        .map(MediaViews::confirmation);
  }

  @MutationMapping
  Mono<MediaViews.UploadIntent> refreshUploadIntent(
      @Argument String intentId, @ContextValue(RequestInterceptor.CALLER) CallContext caller) {
    return Authenticated.request(caller, () -> MediaRequests.refresh(intentId))
        .flatMap(request -> media.refreshUploadIntent(caller, request))
        .map(MediaViews::intent);
  }
}
