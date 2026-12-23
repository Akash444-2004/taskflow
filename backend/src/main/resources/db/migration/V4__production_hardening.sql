ALTER TABLE assistant_pending_actions
    ADD COLUMN details_json TEXT NOT NULL DEFAULT '[]';

-- Bumped on password changes so already-issued access tokens stop working
-- immediately instead of remaining valid until their 15 minute expiry.
ALTER TABLE users
    ADD COLUMN token_version BIGINT NOT NULL DEFAULT 0;
