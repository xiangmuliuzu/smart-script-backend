# 管理端个人收益查询

`IncomeManageController` 使用 `/api/v1/admin/copyright/income` 前缀，以下均为 GET。

| 路径 | 权限 | 返回 |
| --- | --- | --- |
| `/accounts` | `smartscript:copyright:income:list` | 账户分页，可传 `keyword` |
| `/accounts/{userId}` | `smartscript:copyright:income:query` | `AjaxResult` 中的账户详情 |
| `/accounts/{userId}/bills` | `smartscript:copyright:income:query` | 账单分页，可传 `billType`、`keyword` |

分页接口默认 `pageNum=1`、`pageSize=10`，返回 `rows` 和 `total`。先检查 `code`，避免将查询失败显示为空账单。
