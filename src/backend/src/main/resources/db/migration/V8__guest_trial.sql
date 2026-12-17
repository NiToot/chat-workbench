CREATE TABLE guest_trial_config (
 id INTEGER PRIMARY KEY CHECK(id=1), enabled BOOLEAN NOT NULL DEFAULT FALSE,
 round_limit INTEGER NOT NULL CHECK(round_limit BETWEEN 1 AND 1000),
 per_minute INTEGER NOT NULL CHECK(per_minute BETWEEN 1 AND 10000),
 daily_limit INTEGER NOT NULL CHECK(daily_limit BETWEEN 1 AND 1000000),
 revision BIGINT NOT NULL DEFAULT 0
);
INSERT INTO guest_trial_config(id,enabled,round_limit,per_minute,daily_limit) VALUES(1,FALSE,10,6,1000);
CREATE TABLE guest_allowed_agents (agent_id UUID PRIMARY KEY REFERENCES agents(id));
CREATE TABLE guest_identities (
 user_id UUID PRIMARY KEY REFERENCES users(id), token_hash VARCHAR(64) NOT NULL UNIQUE,
 expires_at TIMESTAMP WITH TIME ZONE NOT NULL,
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE guest_trial_requests (
 request_id UUID PRIMARY KEY REFERENCES model_requests(id), user_id UUID NOT NULL REFERENCES guest_identities(user_id),
 state VARCHAR(20) NOT NULL CHECK(state IN ('reserved','charged','held','released')),
 output_started BOOLEAN NOT NULL DEFAULT FALSE,
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_guest_requests_user ON guest_trial_requests(user_id,state);
CREATE INDEX ix_guest_requests_date ON guest_trial_requests(created_at);
