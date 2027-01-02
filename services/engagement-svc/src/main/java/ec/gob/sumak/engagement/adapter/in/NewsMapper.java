package ec.gob.sumak.engagement.adapter.in;

import com.google.protobuf.Timestamp;
import ec.gob.sumak.contracts.engagement.v1.NewsBlockContent;
import ec.gob.sumak.contracts.engagement.v1.NewsCommandResponse;
import ec.gob.sumak.contracts.engagement.v1.NewsView;
import ec.gob.sumak.engagement.application.NewsReceipt;
import ec.gob.sumak.engagement.domain.BlockKind;
import ec.gob.sumak.engagement.domain.LocalizedText;
import ec.gob.sumak.engagement.domain.NewsArticle;
import ec.gob.sumak.engagement.domain.NewsBlock;
import ec.gob.sumak.engagement.domain.NewsContent;
import java.time.Instant;

/** Converts between the protobuf messages and the domain. Pure mapping, no logging. */
final class NewsMapper {
  private NewsMapper() {}

  static NewsContent content(ec.gob.sumak.contracts.engagement.v1.NewsContent source) {
    return new NewsContent(
        text(source.getTag()),
        source.getIcon(),
        text(source.getTitle()),
        text(source.getExcerpt()),
        text(source.getAuthor()),
        source.getBlocksList().stream()
            .map(b -> new NewsBlock(BlockKind.parse(b.getKind()), text(b.getText())))
            .toList());
  }

  static NewsCommandResponse response(NewsReceipt receipt) {
    return NewsCommandResponse.newBuilder()
        .setNewsId(receipt.newsId().toString())
        .setStatus(receipt.status().name())
        .setRowVersion(receipt.rowVersion())
        .build();
  }

  static NewsView view(NewsArticle article) {
    var view =
        NewsView.newBuilder()
            .setNewsId(article.id().toString())
            .setStatus(article.status().name())
            .setContent(content(article.content()))
            .setUpdatedAt(timestamp(article.updatedAt()))
            .setRowVersion(article.rowVersion());
    article.publishedAt().ifPresent(at -> view.setPublishedAt(timestamp(at)));
    return view.build();
  }

  private static ec.gob.sumak.contracts.engagement.v1.NewsContent content(NewsContent c) {
    var message =
        ec.gob.sumak.contracts.engagement.v1.NewsContent.newBuilder()
            .setTag(text(c.tag()))
            .setIcon(c.icon())
            .setTitle(text(c.title()))
            .setExcerpt(text(c.excerpt()))
            .setAuthor(text(c.author()));
    c.blocks()
        .forEach(
            b ->
                message.addBlocks(
                    NewsBlockContent.newBuilder()
                        .setKind(b.kind().wireName())
                        .setText(text(b.text()))));
    return message.build();
  }

  private static LocalizedText text(ec.gob.sumak.contracts.engagement.v1.LocalizedText source) {
    return new LocalizedText(source.getEs(), source.getKi());
  }

  private static ec.gob.sumak.contracts.engagement.v1.LocalizedText text(LocalizedText source) {
    var message =
        ec.gob.sumak.contracts.engagement.v1.LocalizedText.newBuilder().setEs(source.es());
    if (source.ki() != null) {
      message.setKi(source.ki());
    }
    return message.build();
  }

  private static Timestamp timestamp(Instant at) {
    return Timestamp.newBuilder().setSeconds(at.getEpochSecond()).setNanos(at.getNano()).build();
  }
}
