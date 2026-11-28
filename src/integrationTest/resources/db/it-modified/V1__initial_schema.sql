-- Steal a Spawner - V1: technical metadata table.
--
-- RULES (see docs/ARCHITECTURE.md, "Migrations"):
--   * Never modify this file once it has been applied anywhere: Flyway stores
--     its checksum and refuses to start if it changes. Add V2__..., V3__... instead.
--   * MariaDB commits DDL statements implicitly: a failed migration cannot be
--     rolled back automatically. Keep one structural change per migration.
--
-- Business tables (players, wallets, spawners...) are NOT created here. They
-- will be added by the phases that implement those features.

CREATE TABLE sas_it_modified (id INT PRIMARY KEY);

CREATE TABLE sas_metadata (
    meta_key   VARCHAR(64)  NOT NULL,
    meta_value VARCHAR(255) NOT NULL,
    updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (meta_key)
) ENGINE = InnoDB
  DEFAULT CHARSET = utf8mb4
  COLLATE = utf8mb4_unicode_ci;

INSERT INTO sas_metadata (meta_key, meta_value) VALUES ('schema.created-by', 'StealASpawner V1');
