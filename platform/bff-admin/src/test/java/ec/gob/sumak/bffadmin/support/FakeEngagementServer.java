package ec.gob.sumak.bffadmin.support;

import ec.gob.sumak.contracts.engagement.v1.ArchiveNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.CreateNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.EngagementServiceGrpc;
import ec.gob.sumak.contracts.engagement.v1.GetNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.ListNewsResponse;
import ec.gob.sumak.contracts.engagement.v1.ListPublishedNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.NewsCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.NewsView;
import ec.gob.sumak.contracts.engagement.v1.PublishNewsRequest;
import ec.gob.sumak.contracts.engagement.v1.UpdateNewsRequest;
import io.grpc.stub.StreamObserver;

/** Loopback stand-in for engagement-svc (EngagementService). */
public final class FakeEngagementServer extends FakeGrpcServer {
  public FakeEngagementServer() {
    start(new Service());
  }

  private final class Service extends EngagementServiceGrpc.EngagementServiceImplBase {
    @Override
    public void createNews(CreateNewsRequest request, StreamObserver<NewsCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void updateNews(UpdateNewsRequest request, StreamObserver<NewsCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void publishNews(PublishNewsRequest request, StreamObserver<NewsCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void archiveNews(ArchiveNewsRequest request, StreamObserver<NewsCommandResponse> out) {
      answer(request, out);
    }

    @Override
    public void listNews(ListNewsRequest request, StreamObserver<ListNewsResponse> out) {
      answer(request, out);
    }

    @Override
    public void getNews(GetNewsRequest request, StreamObserver<NewsView> out) {
      answer(request, out);
    }

    @Override
    public void listPublishedNews(
        ListPublishedNewsRequest request, StreamObserver<ListNewsResponse> out) {
      answer(request, out);
    }

    @Override
    public void getPublishedNews(GetNewsRequest request, StreamObserver<NewsView> out) {
      answer(request, out);
    }
  }
}
