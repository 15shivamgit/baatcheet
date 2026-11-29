-- Baatcheet schema v1 (docs/specs/03-data-model.md §4).
-- Never edit this file after it has been applied anywhere: add V2__*.sql instead.

CREATE TABLE users (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    username       VARCHAR(20)  NOT NULL,
    username_key   VARCHAR(20)  NOT NULL UNIQUE,          -- lower(username): case-insensitive uniqueness
    display_name   VARCHAR(40),
    password_hash  VARCHAR(100) NOT NULL,                 -- BCrypt with {bcrypt} prefix (T2.03)
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    last_seen_at   TIMESTAMPTZ
);

CREATE TABLE rooms (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    slug         VARCHAR(80)  NOT NULL UNIQUE,            -- 'general', or 'dm-12-57' for DIRECT rooms (ADR-010)
    name         VARCHAR(60)  NOT NULL,
    description  VARCHAR(280),
    type         VARCHAR(10)  NOT NULL CHECK (type IN ('PUBLIC', 'PRIVATE', 'DIRECT')),
    created_by   BIGINT       REFERENCES users (id),
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);

CREATE TABLE room_members (
    room_id               BIGINT      NOT NULL REFERENCES rooms (id) ON DELETE CASCADE,
    user_id               BIGINT      NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role                  VARCHAR(10) NOT NULL CHECK (role IN ('OWNER', 'MEMBER')),
    joined_at             TIMESTAMPTZ NOT NULL DEFAULT now(),
    last_read_message_id  BIGINT,                         -- Phase 3 (FR-303)
    PRIMARY KEY (room_id, user_id)
);
CREATE INDEX idx_room_members_user ON room_members (user_id);

CREATE TABLE messages (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    room_id        BIGINT       NOT NULL REFERENCES rooms (id) ON DELETE CASCADE,
    sender_id      BIGINT       REFERENCES users (id) ON DELETE SET NULL,   -- NULL for SYSTEM messages
    type           VARCHAR(10)  NOT NULL CHECK (type IN ('TEXT', 'ACTION', 'SYSTEM')),
    content        TEXT         NOT NULL CHECK (char_length(content) BETWEEN 1 AND 2000),
    client_msg_id  UUID,
    created_at     TIMESTAMPTZ  NOT NULL DEFAULT now(),
    edited_at      TIMESTAMPTZ,                           -- Phase 3 (FR-305)
    deleted_at     TIMESTAMPTZ,                           -- Phase 3 (FR-305), soft delete
    CONSTRAINT uq_messages_client_id UNIQUE (sender_id, client_msg_id)
);
CREATE INDEX idx_messages_room_id_desc ON messages (room_id, id DESC);

INSERT INTO rooms (slug, name, description, type)
VALUES ('general', 'General', 'Everyone is here', 'PUBLIC');
