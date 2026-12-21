-- SCRUM-335: territory owned by geo-svc (docs/10_Datos/geo-svc.md).
-- The extension is created by the database bootstrap (it needs a privileged role); this is a
-- no-op there. Applied migrations are never edited; recovery is roll-forward only.
CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE territorial_unit (
    id UUID PRIMARY KEY,
    code VARCHAR(40) NOT NULL UNIQUE,
    name VARCHAR(160) NOT NULL,
    kind VARCHAR(20) NOT NULL,
    parent_id UUID REFERENCES territorial_unit (id),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT ck_territorial_unit_kind CHECK (kind IN ('CANTON', 'PARISH', 'SECTOR'))
);

CREATE INDEX ix_territorial_unit_parent ON territorial_unit (parent_id, kind, active);

CREATE TABLE territory_polygon_version (
    id UUID PRIMARY KEY,
    unit_id UUID NOT NULL REFERENCES territorial_unit (id),
    version INTEGER NOT NULL,
    geom geometry(MultiPolygon, 4326) NOT NULL,
    source_ref VARCHAR(500) NOT NULL,
    effective_from DATE NOT NULL,
    effective_until DATE,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    row_version BIGINT NOT NULL DEFAULT 1,
    CONSTRAINT uq_territory_polygon_version UNIQUE (unit_id, version),
    CONSTRAINT ck_territory_polygon_version_number CHECK (version > 0),
    CONSTRAINT ck_territory_polygon_valid CHECK (ST_IsValid(geom)),
    CONSTRAINT ck_territory_polygon_dates
        CHECK (effective_until IS NULL OR effective_until >= effective_from),
    CONSTRAINT ck_territory_polygon_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED'))
);

CREATE UNIQUE INDEX uq_territory_polygon_published
    ON territory_polygon_version (unit_id) WHERE status = 'PUBLISHED';
CREATE INDEX ix_territory_polygon_geom ON territory_polygon_version USING GIST (geom);
