-- 登录用户表（t_user）
-- 密码由 BCrypt 保存，不可存明文。
CREATE TABLE IF NOT EXISTS t_user (
    id          VARCHAR(32)  NOT NULL PRIMARY KEY,
    username    VARCHAR(64)  NOT NULL,
    password    VARCHAR(100) NOT NULL,
    avatar      VARCHAR(255),
    role        VARCHAR(32)  NOT NULL,
    create_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    update_time TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    deleted     SMALLINT     NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX IF NOT EXISTS uk_user_username
    ON t_user (username)
    WHERE deleted = 0;

COMMENT ON TABLE t_user IS '系统登录用户';
COMMENT ON COLUMN t_user.password IS 'BCrypt 密码摘要';
COMMENT ON COLUMN t_user.role IS '用户角色，admin 为管理员';

-- 演示管理员：admin / Admin@123456
-- 首次登录后请立即在页面中修改密码。
INSERT INTO t_user (id, username, password, avatar, role, create_time, update_time, deleted)
SELECT
    '1935000000000000901',
    'admin',
    '$2a$10$ySR5AHOm0U2ZgaZ.RNl1PO.Dtadq8DR3pLbgYO/Rsf0r2u2rULa26',
    NULL,
    'admin',
    CURRENT_TIMESTAMP,
    CURRENT_TIMESTAMP,
    0
WHERE NOT EXISTS (
    SELECT 1 FROM t_user WHERE username = 'admin' AND deleted = 0
);
