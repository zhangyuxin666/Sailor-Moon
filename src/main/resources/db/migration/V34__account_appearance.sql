-- 旧账号没有数据库装扮。NULL 与已主动选择第一套（0）不同，允许旧设备首次同步。
ALTER TABLE accounts
    ADD COLUMN appearance_index smallint CHECK (appearance_index BETWEEN 0 AND 8),
    ADD COLUMN appearance_version bigint NOT NULL DEFAULT 0 CHECK (appearance_version >= 0);
