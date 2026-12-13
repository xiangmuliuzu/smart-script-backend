-- 2026-12-13 后端性能优化 P0 索引迁移脚本
-- 幂等：通过 information_schema.tables 与 information_schema.statistics 双重检查，
--       表存在且索引尚不存在时才创建，可安全重复执行。

DROP PROCEDURE IF EXISTS sp_add_perf_index_if_absent;

DELIMITER $$
CREATE PROCEDURE sp_add_perf_index_if_absent(
    IN p_table VARCHAR(64),
    IN p_index VARCHAR(64),
    IN p_columns VARCHAR(255)
)
BEGIN
    DECLARE v_table_exists INT DEFAULT 0;
    DECLARE v_index_exists INT DEFAULT 0;

    SELECT COUNT(*) INTO v_table_exists
    FROM information_schema.tables
    WHERE table_schema = DATABASE()
      AND table_name = p_table;

    IF v_table_exists > 0 THEN
        SELECT COUNT(*) INTO v_index_exists
        FROM information_schema.statistics
        WHERE table_schema = DATABASE()
          AND table_name = p_table
          AND index_name = p_index;

        IF v_index_exists = 0 THEN
            SET @ddl = CONCAT('ALTER TABLE `', p_table, '` ADD INDEX `', p_index, '` (', p_columns, ')');
            PREPARE stmt FROM @ddl;
            EXECUTE stmt;
            DEALLOCATE PREPARE stmt;
        END IF;
    END IF;
END$$
DELIMITER ;

-- 1. 审核记录：作品/视频最新审核状态与读者可见性子查询覆盖索引
CALL sp_add_perf_index_if_absent('sys_review_record', 'idx_perf_review_target_latest', 'target_type, target_id, created_at, review_id, status');

-- 2. 黑名单风控热路径查询
CALL sp_add_perf_index_if_absent('sys_blacklist', 'idx_perf_blacklist_target_status', 'target_type, target_value, status');

-- 3. 聊天会话参与方与询盘关联查询
CALL sp_add_perf_index_if_absent('sys_chat_session', 'idx_perf_chat_session_user2', 'user2_id');
CALL sp_add_perf_index_if_absent('sys_chat_session', 'idx_perf_chat_session_admin', 'assigned_admin_id');
CALL sp_add_perf_index_if_absent('sys_chat_session', 'idx_perf_chat_session_inquiry', 'inquiry_id');

-- 4. 合同买卖双方列表按时间排序
CALL sp_add_perf_index_if_absent('sys_contract', 'idx_perf_contract_buyer_created', 'buyer_id, created_at');
CALL sp_add_perf_index_if_absent('sys_contract', 'idx_perf_contract_seller_created', 'seller_id, created_at');

-- 5. 需求广场承接人与征集截止扫描
CALL sp_add_perf_index_if_absent('sys_demand', 'idx_perf_demand_accepted_creator', 'accepted_creator_id');
CALL sp_add_perf_index_if_absent('sys_demand', 'idx_perf_demand_status_deadline', 'status, deadline');

-- 6. 作品列表：作者工作台、书城热门与最新排序
CALL sp_add_perf_index_if_absent('sys_work', 'idx_perf_work_author_del_upd', 'author_id, is_deleted, update_time');
CALL sp_add_perf_index_if_absent('sys_work', 'idx_perf_work_del_status_view', 'is_deleted, status, view_count');
CALL sp_add_perf_index_if_absent('sys_work', 'idx_perf_work_del_status_ctime', 'is_deleted, status, create_time');

-- 7. 订单：章节授权/书架判定与买卖双方订单列表
CALL sp_add_perf_index_if_absent('sys_order', 'idx_perf_order_buyer_work_status', 'buyer_id, work_id, status');
CALL sp_add_perf_index_if_absent('sys_order', 'idx_perf_order_buyer_status_ctime', 'buyer_id, status, created_at');
CALL sp_add_perf_index_if_absent('sys_order', 'idx_perf_order_seller_status_ctime', 'seller_id, status, created_at');

-- 8. 版权授权：阅读权限与书架查询
CALL sp_add_perf_index_if_absent('sys_copyright_authorization', 'idx_perf_auth_licensee_work_status', 'licensee_id, work_id, status');

-- 9. 聊天消息分页与未读统计
CALL sp_add_perf_index_if_absent('sys_chat_message', 'idx_perf_chat_msg_session_id', 'session_id, message_id');
CALL sp_add_perf_index_if_absent('sys_chat_message', 'idx_perf_chat_msg_unread', 'session_id, sender_id, is_read');

-- 10. 实名认证最新状态查询
CALL sp_add_perf_index_if_absent('user_real_name_auth', 'idx_perf_real_name_user_id', 'user_id, id');

-- 11. 阅读记录幂等查重
CALL sp_add_perf_index_if_absent('sys_read_record', 'idx_perf_read_record_user_work_ch', 'user_id, work_id, chapter_id, created_at');

-- 12. 举报按目标聚合查询
CALL sp_add_perf_index_if_absent('sys_report', 'idx_perf_report_target', 'target_type, target_id');

DROP PROCEDURE IF EXISTS sp_add_perf_index_if_absent;
