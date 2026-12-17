CREATE TABLE wechat_oauth_transactions (
 state_hash VARCHAR(64) PRIMARY KEY, browser_hash VARCHAR(64) NOT NULL,
 qr_id UUID, expires_at TIMESTAMP WITH TIME ZONE NOT NULL, used BOOLEAN NOT NULL DEFAULT FALSE
);
CREATE TABLE wechat_login_requests (
 id UUID PRIMARY KEY, scan_hash VARCHAR(64) NOT NULL UNIQUE, browser_hash VARCHAR(64) NOT NULL,
 check_code VARCHAR(6) NOT NULL, device_label VARCHAR(80) NOT NULL,
 status VARCHAR(20) NOT NULL CHECK(status IN ('pending','authorized','approved','cancelled','consumed')),
 user_id UUID REFERENCES users(id), created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE TABLE wechat_device_sessions (
 token_hash VARCHAR(64) PRIMARY KEY, user_id UUID NOT NULL REFERENCES users(id),
 auth_method VARCHAR(20) NOT NULL CHECK(auth_method IN ('mobile_oauth','desktop_qr')),
 expires_at TIMESTAMP WITH TIME ZONE NOT NULL, last_seen_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX ix_wechat_devices_user ON wechat_device_sessions(user_id);
CREATE INDEX ix_wechat_login_expiry ON wechat_login_requests(expires_at);
