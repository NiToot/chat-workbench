CREATE TABLE ai_provider_backups (
    id UUID PRIMARY KEY,
    priority INTEGER NOT NULL UNIQUE,
    endpoint VARCHAR(2000) NOT NULL,
    encrypted_key TEXT NOT NULL
);
ALTER TABLE agents ADD COLUMN source_url VARCHAR(1000);
ALTER TABLE model_requests ADD COLUMN provider_route VARCHAR(50);
ALTER TABLE model_requests ADD COLUMN attempted_routes VARCHAR(300);
UPDATE ai_provider_config SET mode='responses',model=CASE WHEN model LIKE 'mock%' THEN '' ELSE model END WHERE mode='mock';
