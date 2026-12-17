CREATE TABLE ai_provider_config (
    id INTEGER PRIMARY KEY CHECK (id = 1),
    revision BIGINT NOT NULL DEFAULT 0,
    mode VARCHAR(20),
    endpoint VARCHAR(2000),
    model VARCHAR(150),
    encrypted_key TEXT,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO ai_provider_config(id) VALUES (1);
