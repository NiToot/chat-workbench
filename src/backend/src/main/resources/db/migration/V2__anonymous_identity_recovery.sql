ALTER TABLE users ADD COLUMN identity_token_hash VARCHAR(64);
ALTER TABLE users ADD COLUMN identity_expires_at TIMESTAMP WITH TIME ZONE;
CREATE UNIQUE INDEX uq_identity_token_hash ON users(identity_token_hash);
