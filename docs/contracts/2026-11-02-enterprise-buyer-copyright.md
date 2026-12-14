# 买方版权材料

`AppTradeCopyrightController` 从登录上下文取得买方身份。`TradeCopyrightService` 检查交割单归属和收货状态。

- `GET /api/v1/trade/copyright/list` 支持 `keyword`、`pageNum`（默认 1）、`pageSize`（默认 10）。业务数据含 `list` 和 `total`。
- `GET /api/v1/trade/copyright/{fileId}` 按材料文件 ID 获取详情。调用方必须是交割单买方且已确认收货。

联调分别验证本人已收货、未收货、其他买方和材料不存在的情况。列表拿到的 `fileId` 不能用订单 ID 替代。
