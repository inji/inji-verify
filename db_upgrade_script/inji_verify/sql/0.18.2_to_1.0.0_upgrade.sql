-- This Source Code Form is subject to the terms of the Mozilla Public
-- License, v. 2.0. If a copy of the MPL was not distributed with this
-- file, You can obtain one at https://mozilla.org/MPL/2.0/.

-- -------------------------------------------------------------------------------------------------
-- Upgrade Script : v0.18.2 to v1.0.0
-- Release name   : 1.0.0-alpha.1, 1.0.0-alpha.2, 1.0.0-rc.2
-- Database       : inji_verify
-- Purpose        : Apply schema changes introduced in 1.0.0-alpha.1; also used for 1.0.0-alpha.2 and 1.0.0-rc.2
-- -------------------------------------------------------------------------------------------------
\c inji_verify

-- -------------------------------------------------------------------------------------------------
-- SECTION 1: Update vp_submission table
-- Introduced in: 1.0.0-alpha.1
-- -------------------------------------------------------------------------------------------------
-- Add primary key constraint on request_id column (with duplicate and idempotency checks)
DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'pk_vp_submission_request_id'
    ) THEN
        RAISE NOTICE 'Constraint pk_vp_submission_request_id already exists, skipping.';
    ELSE
        IF EXISTS (
            SELECT request_id FROM vp_submission
            GROUP BY request_id HAVING COUNT(*) > 1
        ) THEN
            RAISE EXCEPTION 'Duplicate request_id values found in vp_submission. Resolve duplicates before applying this migration.';
        END IF;

        ALTER TABLE vp_submission
        ADD CONSTRAINT pk_vp_submission_request_id
        PRIMARY KEY (request_id);
    END IF;
END $$;

-- -------------------------------------------------------------------------------------------------
-- SECTION 2: Drop presentation_definition table
-- Introduced in: 1.0.0-alpha.1
-- -------------------------------------------------------------------------------------------------
DROP TABLE IF EXISTS presentation_definition;

-- -------------------------------------------------------------------------------------------------
-- SECTION 3: Add response encryption columns to authorization_request_details (direct_post.jwt)
-- Introduced in: 1.0.0-rc.2
-- -------------------------------------------------------------------------------------------------
ALTER TABLE authorization_request_details
    ADD COLUMN IF NOT EXISTS response_encryption_kid character varying(64),
    ADD COLUMN IF NOT EXISTS response_encryption_private_key text,
    ADD COLUMN IF NOT EXISTS response_encryption_public_jwk text;
CREATE UNIQUE INDEX IF NOT EXISTS idx_auth_req_response_encryption_kid
    ON authorization_request_details (response_encryption_kid)
    WHERE response_encryption_kid IS NOT NULL;
COMMENT ON COLUMN authorization_request_details.response_encryption_kid IS 'Response Encryption Kid: key ID of the per-request response encryption key, set only for response_mode direct_post.jwt';
COMMENT ON COLUMN authorization_request_details.response_encryption_private_key IS 'Response Encryption Private Key: per-request private key, encrypted with the service wrapping key; set only for response_mode direct_post.jwt and cleared after use';
COMMENT ON COLUMN authorization_request_details.response_encryption_public_jwk IS 'Response Encryption Public JWK: public key sent to the Wallet in client_metadata.jwks; set only for response_mode direct_post.jwt';
