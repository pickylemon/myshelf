CREATE TABLE auth_sessions (
                               id UUID PRIMARY KEY,
                               user_id UUID NOT NULL,
                               created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                               expires_at TIMESTAMPTZ NOT NULL,
                               revoked_at TIMESTAMPTZ,

                               CONSTRAINT fk_auth_sessions_user
                                   FOREIGN KEY (user_id) REFERENCES users(id)
                                       ON DELETE CASCADE
);

CREATE TABLE refresh_tokens (
                                id UUID PRIMARY KEY,
                                auth_session_id UUID NOT NULL,
                                token_hash VARCHAR(64) NOT NULL,
                                created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
                                used_at TIMESTAMPTZ,

                                CONSTRAINT fk_refresh_tokens_auth_session
                                    FOREIGN KEY (auth_session_id) REFERENCES auth_sessions(id)
                                        ON DELETE CASCADE,

                                CONSTRAINT uk_refresh_tokens_token_hash
                                    UNIQUE (token_hash)
);

CREATE INDEX idx_auth_sessions_user_id
    ON auth_sessions(user_id);

CREATE INDEX idx_refresh_tokens_auth_session_id
    ON refresh_tokens(auth_session_id);

CREATE UNIQUE INDEX uk_refresh_tokens_unused_per_session
    ON refresh_tokens(auth_session_id)
    WHERE used_at IS NULL;