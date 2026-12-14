CREATE SCHEMA IF NOT EXISTS verify;

CREATE TABLE IF NOT EXISTS verify.authorization_request_details (
    request_id character varying(40) NOT NULL,
    transaction_id character varying(40) NOT NULL,
    authorization_details text NOT NULL,
    expires_at bigint NOT NULL,
    response_encryption_kid character varying(64),
    response_encryption_private_key text,
    response_encryption_public_jwk text
);

CREATE UNIQUE INDEX IF NOT EXISTS idx_auth_req_response_encryption_kid
    ON verify.authorization_request_details (response_encryption_kid)
    WHERE response_encryption_kid IS NOT NULL;

CREATE TABLE IF NOT EXISTS verify.vc_submission(
    transaction_id character varying(40) NOT NULL,
    vc text NOT NULL
);

CREATE TABLE IF NOT EXISTS verify.vp_submission(
    request_id character varying(40) NOT NULL,
    vp_token VARCHAR NOT NULL,
    presentation_submission text NOT NULL,
    error character varying(100) NULL,
    error_description character varying(200) NULL
);