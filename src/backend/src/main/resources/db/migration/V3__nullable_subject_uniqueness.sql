ALTER TABLE agent_access_rules ADD CONSTRAINT uq_agent_subject_nullsafe
 UNIQUE NULLS NOT DISTINCT (org_id,agent_id,subject_kind,membership_id,role_id);
ALTER TABLE data_scope_grants ADD CONSTRAINT uq_scope_subject_nullsafe
 UNIQUE NULLS NOT DISTINCT (org_id,subject_kind,membership_id,role_id,permission_id,scope);
