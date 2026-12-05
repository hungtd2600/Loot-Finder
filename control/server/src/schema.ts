export const schema = [
 `CREATE TABLE IF NOT EXISTS admins (id VARCHAR(20) PRIMARY KEY, email VARCHAR(254) NOT NULL UNIQUE, password_hash VARCHAR(256) NOT NULL)`,
 `CREATE TABLE IF NOT EXISTS admin_sessions (digest CHAR(64) PRIMARY KEY, expires_at BIGINT NOT NULL, INDEX(expires_at))`,
 `CREATE TABLE IF NOT EXISTS pairing_codes (digest CHAR(64) PRIMARY KEY, expires_at BIGINT NOT NULL, used_at BIGINT NULL, INDEX(expires_at))`,
 `CREATE TABLE IF NOT EXISTS devices (id CHAR(36) PRIMARY KEY, name VARCHAR(100) NOT NULL, model VARCHAR(100) NOT NULL, token_hash CHAR(64) NOT NULL UNIQUE, created_at BIGINT NOT NULL, last_seen BIGINT NULL, revoked_at BIGINT NULL, revision BIGINT NOT NULL DEFAULT 0, telemetry JSON NULL)`,
 `CREATE TABLE IF NOT EXISTS commands (id CHAR(36) PRIMARY KEY, device_id CHAR(36) NOT NULL, revision BIGINT NOT NULL, type VARCHAR(30) NOT NULL, session_id VARCHAR(100) NULL, config JSON NULL, created_at BIGINT NOT NULL, expires_at BIGINT NULL, state VARCHAR(20) NOT NULL, message VARCHAR(2000) NOT NULL DEFAULT '', INDEX(device_id,revision), INDEX(device_id,state))`,
 `CREATE TABLE IF NOT EXISTS device_events (id CHAR(36) PRIMARY KEY, device_id CHAR(36) NOT NULL, occurred_at BIGINT NOT NULL, received_at BIGINT NOT NULL, session_id VARCHAR(100) NULL, phase VARCHAR(80) NOT NULL, message TEXT NOT NULL, command_id CHAR(36) NULL, INDEX(device_id,received_at))`,
 `CREATE TABLE IF NOT EXISTS device_photos (id CHAR(36) PRIMARY KEY, device_id CHAR(36) NOT NULL, captured_at BIGINT NOT NULL, received_at BIGINT NOT NULL, session_id VARCHAR(100) NULL, phase VARCHAR(80) NOT NULL, reason VARCHAR(300) NOT NULL, bytes INT NOT NULL, image MEDIUMBLOB NOT NULL, INDEX(device_id,received_at))`,
 `ALTER TABLE devices ADD COLUMN IF NOT EXISTS photo_revision BIGINT NOT NULL DEFAULT 0`,
 `CREATE TABLE IF NOT EXISTS run_sessions (device_id CHAR(36) NOT NULL, session_id VARCHAR(100) NOT NULL, started_at BIGINT NOT NULL, updated_at BIGINT NOT NULL, completed INT NOT NULL, house INT NOT NULL, phase VARCHAR(80) NOT NULL, desired VARCHAR(20) NOT NULL, config JSON NULL, PRIMARY KEY(device_id,session_id), INDEX(device_id,updated_at))`,
];
