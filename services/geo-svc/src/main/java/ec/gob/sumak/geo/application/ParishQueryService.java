package ec.gob.sumak.geo.application;

import ec.gob.sumak.geo.application.port.TerritoryReader;
import ec.gob.sumak.geo.domain.Parish;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class ParishQueryService {
  private static final Logger LOG = LoggerFactory.getLogger(ParishQueryService.class);

  private final TerritoryReader territory;

  public ParishQueryService(TerritoryReader territory) {
    this.territory = territory;
  }

  public List<Parish> activeParishes() {
    var parishes = territory.activeParishes();
    LOG.atDebug().addKeyValue("operation", "list_parishes").log("{} parishes", parishes.size());
    return parishes;
  }
}
