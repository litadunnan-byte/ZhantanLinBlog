-- 文件可在应用外编辑或复制，保留每条路径，不能强制历史 slug 唯一。
CREATE TABLE library_file_index (
    owner_id BIGINT NOT NULL,
    source_path VARCHAR(700) COLLATE utf8mb4_0900_bin NOT NULL,
    slug VARCHAR(120) COLLATE utf8mb4_0900_bin NOT NULL,
    file_stamp VARCHAR(80) NOT NULL,
    PRIMARY KEY (owner_id, source_path),
    KEY idx_library_slug (owner_id, slug),
    FOREIGN KEY (owner_id) REFERENCES users(id) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
