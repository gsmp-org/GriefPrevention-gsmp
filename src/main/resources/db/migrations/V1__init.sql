CREATE TABLE countries (
    id BIGINT NOT NULL PRIMARY KEY,
    name VARCHAR(64) NOT NULL,
    name_lower VARCHAR(64) NOT NULL UNIQUE,
    owner_uuid VARCHAR(36) NOT NULL,
    world_key VARCHAR(128) NOT NULL,
    created_at BIGINT NOT NULL,
    main_claim_id BIGINT NULL
);
CREATE TABLE country_members (
    country_id BIGINT NOT NULL,
    player_uuid VARCHAR(36) NOT NULL,
    member_role VARCHAR(16) NOT NULL,
    PRIMARY KEY (country_id, player_uuid)
);
CREATE TABLE country_flags (
    country_id BIGINT NOT NULL,
    flag VARCHAR(32) NOT NULL,
    flag_value VARCHAR(512) NOT NULL,
    PRIMARY KEY (country_id, flag)
);
CREATE TABLE claims (
    claim_id BIGINT NOT NULL PRIMARY KEY,
    country_id BIGINT NOT NULL,
    claim_kind VARCHAR(8) NOT NULL,
    world_key VARCHAR(128) NOT NULL,
    min_x INTEGER NOT NULL,
    min_z INTEGER NOT NULL,
    max_x INTEGER NOT NULL,
    max_z INTEGER NOT NULL,
    over_limit INTEGER NOT NULL DEFAULT 0,
    owner_uuid VARCHAR(36) NOT NULL
);
CREATE INDEX idx_claims_country ON claims (country_id);
CREATE TABLE ledger (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    player_uuid VARCHAR(36) NOT NULL,
    entry_type VARCHAR(24) NOT NULL,
    amount TEXT NOT NULL,
    entry_status VARCHAR(16) NOT NULL,
    payload TEXT NOT NULL,
    country_id BIGINT NULL,
    created_at BIGINT NOT NULL,
    updated_at BIGINT NOT NULL,
    note TEXT NOT NULL
);
CREATE INDEX idx_ledger_status ON ledger (entry_status, created_at);
CREATE INDEX idx_ledger_player ON ledger (player_uuid, created_at);
CREATE INDEX idx_ledger_country ON ledger (country_id);
CREATE TABLE balance_caps (
    player_uuid VARCHAR(36) NOT NULL PRIMARY KEY,
    cap_amount TEXT NOT NULL
);
CREATE TABLE overflow (
    player_uuid VARCHAR(36) NOT NULL PRIMARY KEY,
    amount TEXT NOT NULL
);
CREATE TABLE balances (
    player_uuid VARCHAR(36) NOT NULL PRIMARY KEY,
    amount TEXT NOT NULL
);
CREATE TABLE meta (
    meta_key VARCHAR(64) NOT NULL PRIMARY KEY,
    meta_value TEXT NOT NULL
);
