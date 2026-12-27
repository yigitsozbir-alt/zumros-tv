-- The administrator may open any account and its sources, and every such access is in the audit
-- log (the owner's decision of 2026-12-27, docs/security.md §6). Additive only.
-- `account_id` is the other account an entry is about; NULL for everything else. These entries
-- have their own limit, so nobody can push them out with failed sign-ins.

ALTER TABLE audit ADD COLUMN account_id TEXT;
CREATE INDEX idx_audit_account ON audit (account_id, id) WHERE account_id IS NOT NULL;
