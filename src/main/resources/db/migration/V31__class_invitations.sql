-- 邀请由班级管理者主动开启。每个班同一时间只保留一个有效码。
CREATE TABLE class_invitations (
    class_id varchar(32) PRIMARY KEY,
    organization_id varchar(32) NOT NULL,
    code varchar(12) NOT NULL UNIQUE,
    expires_at timestamptz NOT NULL,
    FOREIGN KEY (organization_id,class_id) REFERENCES class_organizations(organization_id,class_id) ON DELETE CASCADE
);
