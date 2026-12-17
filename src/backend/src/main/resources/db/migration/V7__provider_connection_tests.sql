CREATE TABLE provider_connection_tests (
 revision BIGINT NOT NULL,
 route VARCHAR(64) NOT NULL,
 ok BOOLEAN NOT NULL,
 tested_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 PRIMARY KEY(revision,route)
);
