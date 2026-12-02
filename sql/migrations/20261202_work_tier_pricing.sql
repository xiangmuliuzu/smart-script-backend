-- 作品三档授权价格（非独家 / 独家 / 改编）
-- 兼容说明：旧数据三列为 NULL，详情页回退展示 sys_work.price；
-- 保存时由服务端校验三档齐全，并把 price 同步为三档最低价。
ALTER TABLE `sys_work`
  ADD COLUMN `price_non_exclusive` decimal(12,2) DEFAULT NULL COMMENT '非独家授权价格' AFTER `price`,
  ADD COLUMN `price_exclusive` decimal(12,2) DEFAULT NULL COMMENT '独家授权价格' AFTER `price_non_exclusive`,
  ADD COLUMN `price_adaptation` decimal(12,2) DEFAULT NULL COMMENT '改编授权价格' AFTER `price_exclusive`;
