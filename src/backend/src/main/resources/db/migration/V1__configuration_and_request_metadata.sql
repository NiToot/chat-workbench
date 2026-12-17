CREATE TABLE users (
 id UUID PRIMARY KEY, status VARCHAR(20) NOT NULL CHECK(status IN ('active','disabled')),
 identity_kind VARCHAR(20) NOT NULL CHECK(identity_kind IN ('anonymous','wechat')),
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP, last_seen_at TIMESTAMP WITH TIME ZONE
);
CREATE TABLE user_identities (
 id UUID PRIMARY KEY,user_id UUID NOT NULL REFERENCES users(id),provider VARCHAR(20) NOT NULL CHECK(provider='wechat'),
 appid VARCHAR(100) NOT NULL,openid VARCHAR(128) NOT NULL,created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(appid,openid)
);
CREATE TABLE organizations (
 id UUID PRIMARY KEY,name VARCHAR(100) NOT NULL,type VARCHAR(20) NOT NULL CHECK(type IN ('demo','enterprise')),
 status VARCHAR(20) NOT NULL CHECK(status IN ('active','disabled')),auth_mode VARCHAR(20) NOT NULL CHECK(auth_mode IN ('demo_open','shadow','enforced')),
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE organization_memberships (
 id UUID PRIMARY KEY,org_id UUID NOT NULL REFERENCES organizations(id),user_id UUID NOT NULL REFERENCES users(id),
 status VARCHAR(20) NOT NULL CHECK(status IN ('active','disabled')),created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,UNIQUE(org_id,user_id),UNIQUE(org_id,id)
);
CREATE TABLE agents (
 id UUID PRIMARY KEY,owner_org_id UUID NOT NULL REFERENCES organizations(id),created_by UUID NOT NULL REFERENCES users(id),
 name VARCHAR(100) NOT NULL,description VARCHAR(500) NOT NULL,visibility VARCHAR(20) NOT NULL CHECK(visibility IN ('demo_all','org','restricted')),
 status VARCHAR(20) NOT NULL CHECK(status IN ('enabled','disabled')),current_version_id UUID,
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(owner_org_id,id),FOREIGN KEY(owner_org_id,created_by) REFERENCES organization_memberships(org_id,user_id)
);
CREATE TABLE agent_versions (
 id UUID PRIMARY KEY,agent_id UUID NOT NULL REFERENCES agents(id),owner_org_id UUID NOT NULL,
 version INTEGER NOT NULL CHECK(version>0),name VARCHAR(100) NOT NULL,description VARCHAR(500) NOT NULL,enabled_snapshot BOOLEAN NOT NULL,
 prompt TEXT NOT NULL,model_config VARCHAR(2000) NOT NULL,created_by UUID NOT NULL REFERENCES users(id),
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(agent_id,version),UNIQUE(agent_id,id),UNIQUE(owner_org_id,id),
 FOREIGN KEY(owner_org_id,agent_id) REFERENCES agents(owner_org_id,id),
 FOREIGN KEY(owner_org_id,created_by) REFERENCES organization_memberships(org_id,user_id)
);
ALTER TABLE agents ADD CONSTRAINT fk_current_version FOREIGN KEY(id,current_version_id) REFERENCES agent_versions(agent_id,id);
CREATE TABLE model_requests (
 id UUID PRIMARY KEY,client_request_id UUID NOT NULL,org_id UUID NOT NULL REFERENCES organizations(id),user_id UUID NOT NULL REFERENCES users(id),
 agent_id UUID NOT NULL,agent_version_id UUID NOT NULL,provider VARCHAR(50) NOT NULL,model VARCHAR(150) NOT NULL,
 provider_request_id VARCHAR(200),retry_of_id UUID,
 status VARCHAR(20) NOT NULL CHECK(status IN ('accepted','dispatched','streaming','succeeded','failed','timeout','unknown','interrupted','rejected')),
 received_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,dispatched_at TIMESTAMP WITH TIME ZONE,finished_at TIMESTAMP WITH TIME ZONE,
 latency_ms BIGINT CHECK(latency_ms>=0),input_tokens BIGINT CHECK(input_tokens>=0),output_tokens BIGINT CHECK(output_tokens>=0),cached_tokens BIGINT CHECK(cached_tokens>=0),
 error_code VARCHAR(60),created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(user_id,client_request_id),UNIQUE(org_id,user_id,id),
 FOREIGN KEY(org_id,user_id) REFERENCES organization_memberships(org_id,user_id),
 FOREIGN KEY(org_id,agent_id) REFERENCES agents(owner_org_id,id),
 FOREIGN KEY(agent_id,agent_version_id) REFERENCES agent_versions(agent_id,id),
 FOREIGN KEY(org_id,user_id,retry_of_id) REFERENCES model_requests(org_id,user_id,id)
);
CREATE INDEX idx_requests_received ON model_requests(org_id,received_at,id);
CREATE INDEX idx_requests_user ON model_requests(org_id,user_id,received_at);
CREATE INDEX idx_requests_status ON model_requests(status,received_at);
CREATE TABLE roles (
 id UUID PRIMARY KEY,org_id UUID NOT NULL REFERENCES organizations(id),code VARCHAR(100) NOT NULL,name VARCHAR(100) NOT NULL,
 status VARCHAR(20) NOT NULL,created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 UNIQUE(org_id,code),UNIQUE(org_id,id)
);
CREATE TABLE permissions (
 id UUID PRIMARY KEY,code VARCHAR(100) NOT NULL UNIQUE,description VARCHAR(500) NOT NULL,status VARCHAR(20) NOT NULL,
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TABLE member_roles (
 id UUID PRIMARY KEY,org_id UUID NOT NULL,membership_id UUID NOT NULL,role_id UUID NOT NULL,
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(org_id,membership_id) REFERENCES organization_memberships(org_id,id),FOREIGN KEY(org_id,role_id) REFERENCES roles(org_id,id),UNIQUE(org_id,membership_id,role_id)
);
CREATE TABLE role_permissions (
 id UUID PRIMARY KEY,org_id UUID NOT NULL,role_id UUID NOT NULL,permission_id UUID NOT NULL REFERENCES permissions(id),
 created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,FOREIGN KEY(org_id,role_id) REFERENCES roles(org_id,id),UNIQUE(org_id,role_id,permission_id)
);
CREATE TABLE agent_access_rules (
 id UUID PRIMARY KEY,org_id UUID NOT NULL,agent_id UUID NOT NULL,subject_kind VARCHAR(20) NOT NULL,membership_id UUID,role_id UUID,
 effect VARCHAR(10) NOT NULL CHECK(effect IN ('allow','deny')),created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(org_id,agent_id) REFERENCES agents(owner_org_id,id),FOREIGN KEY(org_id,membership_id) REFERENCES organization_memberships(org_id,id),
 FOREIGN KEY(org_id,role_id) REFERENCES roles(org_id,id),
 CHECK((subject_kind='all_members' AND membership_id IS NULL AND role_id IS NULL) OR (subject_kind='member' AND membership_id IS NOT NULL AND role_id IS NULL) OR (subject_kind='role' AND role_id IS NOT NULL AND membership_id IS NULL)),
 UNIQUE(org_id,agent_id,subject_kind,membership_id,role_id)
);
CREATE TABLE data_scope_grants (
 id UUID PRIMARY KEY,org_id UUID NOT NULL REFERENCES organizations(id),subject_kind VARCHAR(20) NOT NULL,membership_id UUID,role_id UUID,
 permission_id UUID NOT NULL REFERENCES permissions(id),resource_type VARCHAR(50) NOT NULL CHECK(resource_type='future_business_data'),
 scope VARCHAR(20) NOT NULL CHECK(scope IN ('own','organization')),created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(org_id,membership_id) REFERENCES organization_memberships(org_id,id),FOREIGN KEY(org_id,role_id) REFERENCES roles(org_id,id),
 CHECK((subject_kind='member' AND membership_id IS NOT NULL AND role_id IS NULL) OR(subject_kind='role' AND role_id IS NOT NULL AND membership_id IS NULL)),
 UNIQUE(org_id,subject_kind,membership_id,role_id,permission_id,scope)
);
