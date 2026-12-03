CREATE TABLE IF NOT EXISTS pb_schema (
    version INT PRIMARY KEY
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS pb_event (
    id CHAR(36) CHARACTER SET ascii PRIMARY KEY,
    session_id CHAR(36) CHARACTER SET ascii,
    kind VARCHAR(8) NOT NULL,
    lobby TEXT NOT NULL,
    mode VARCHAR(16) NOT NULL,
    arena TEXT,
    status VARCHAR(10) NOT NULL,
    winning_team VARCHAR(16),
    winner_uuid CHAR(36) CHARACTER SET ascii,
    started_utc DATETIME(3) NOT NULL,
    ended_utc DATETIME(3) NULL,
    completed_rounds INT NULL,
    ember_score INT NULL,
    ice_score INT NULL,
    fingerprint BINARY(32) NOT NULL,
    INDEX pb_event_report (kind,status,ended_utc,id),
    INDEX pb_event_session (session_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS pb_participant (
    event_id CHAR(36) CHARACTER SET ascii NOT NULL,
    player_uuid CHAR(36) CHARACTER SET ascii NOT NULL,
    team VARCHAR(16),
    departed BOOLEAN NOT NULL,
    games INT NOT NULL,
    wins INT NOT NULL,
    kills INT NOT NULL,
    deaths INT NOT NULL,
    revives INT NOT NULL,
    PRIMARY KEY (event_id,player_uuid),
    INDEX pb_participant_player (player_uuid),
    FOREIGN KEY (event_id) REFERENCES pb_event(id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS pb_event_gun (
    event_id CHAR(36) CHARACTER SET ascii NOT NULL,
    player_uuid CHAR(36) CHARACTER SET ascii NOT NULL,
    gun VARCHAR(24) CHARACTER SET ascii NOT NULL,
    uses_count INT NOT NULL,
    shots INT NOT NULL,
    hits INT NOT NULL,
    PRIMARY KEY (event_id,player_uuid,gun),
    FOREIGN KEY (event_id,player_uuid) REFERENCES pb_participant(event_id,player_uuid)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS pb_legacy (
    player_uuid CHAR(36) CHARACTER SET ascii PRIMARY KEY,
    source_hash BINARY(32) NOT NULL,
    games INT NOT NULL,
    wins INT NOT NULL,
    kills INT NOT NULL,
    deaths INT NOT NULL,
    revives INT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS pb_legacy_gun (
    player_uuid CHAR(36) CHARACTER SET ascii NOT NULL,
    gun VARCHAR(24) CHARACTER SET ascii NOT NULL,
    uses_count INT NOT NULL,
    shots INT NOT NULL,
    hits INT NOT NULL,
    PRIMARY KEY (player_uuid,gun),
    FOREIGN KEY (player_uuid) REFERENCES pb_legacy(player_uuid)
) ENGINE=InnoDB;

CREATE OR REPLACE VIEW pb_rounds AS SELECT * FROM pb_event WHERE kind='ROUND';
CREATE OR REPLACE VIEW pb_sessions AS SELECT * FROM pb_event WHERE kind='SESSION';
CREATE OR REPLACE VIEW pb_round_results AS
    SELECT p.*, IF(p.deaths=0,p.kills,p.kills/p.deaths) AS kd
    FROM pb_participant p JOIN pb_rounds e ON e.id=p.event_id WHERE e.status='COMPLETED';
CREATE OR REPLACE VIEW pb_session_totals AS
    SELECT p.*, IF(p.deaths=0,p.kills,p.kills/p.deaths) AS kd
    FROM pb_participant p JOIN pb_sessions e ON e.id=p.event_id;
CREATE OR REPLACE VIEW pb_lifetime_totals AS
    SELECT player_uuid, SUM(games) games, SUM(wins) wins, SUM(kills) kills,
           SUM(deaths) deaths, SUM(revives) revives
    FROM (SELECT player_uuid,games,wins,kills,deaths,revives FROM pb_round_results
          UNION ALL SELECT player_uuid,games,wins,kills,deaths,revives FROM pb_legacy) totals
    GROUP BY player_uuid;
CREATE OR REPLACE VIEW pb_latest_event AS
    SELECT * FROM pb_event WHERE status='COMPLETED' ORDER BY ended_utc DESC,id DESC LIMIT 1;
CREATE OR REPLACE VIEW pb_latest_top3 AS
    SELECT * FROM (
        SELECT p.*, RANK() OVER (ORDER BY kills DESC,deaths ASC) AS place
        FROM pb_participant p JOIN pb_latest_event e ON e.id=p.event_id WHERE p.games>0
    ) ranked WHERE place<=3;
