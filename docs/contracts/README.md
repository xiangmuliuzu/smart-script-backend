# 跨端联调

以下路径相对后端根地址。Web 通过代理加 `/dev-api` 或 `/prod-api`，Flutter 默认 `BASE_URL` 已含 `/api/v1`。请求受保护资源时发送 `Authorization: Bearer <token>`。

## 账号与会话

- 管理端使用若依 `/login`、`/getInfo`、`/getRouters`。找回密码依次 POST 到 `/api/v1/pc-auth/admin/sms/send` 和 `/api/v1/pc-auth/admin/password/reset`。
- 普通用户认证以 `/api/v1/auth` 为前缀。协议用 `GET /agreements`，发送验证码用 `POST /sms/send` 或 `POST /email/send`。注册、短信登录和重置密码分别 POST 到 `/register`、`/sms/login`、`/password/reset`。登录恢复用 `GET /getInfo`，退出用 `POST /logout`。
- 扫码登录由网页创建并轮询票据（`/qr/create`、`/qr/poll`），App 扫码并确认（`/qr/scan`、`/qr/confirm`）。网页中止使用 `/qr/abort`，App 取消使用 `/qr/cancel`，均为 POST。
- 发生登录失效时核对令牌、账号状态和会话数量。App 和普通用户门户登录会影响同一账号的会话额度。

## 用户和实名审核

管理端通过 `GET /api/v1/admin/app-users` 查询用户，详情追加 `/{userId}`。角色和账号状态分别 PUT 到详情路径的 `/roles` 和 `/status`。

用户用 `GET /api/v1/users/me/real-name` 查看状态，首次提交向同一路径 POST，驳回重提追加 `/resubmit`。用 `multipart/form-data` 提交 `realName`、`idNumber`、`front` 和 `back`。二要素明确不匹配时需修正资料。核验通过或通道不可用时进入人工审核。

管理端从 `/api/v1/admin/real-name-applications` 获取列表和 `/{applicationId}` 详情。使用 `PUT /{applicationId}/decision` 审核待处理申请，`PENDING` 可转为 `APPROVED` 或 `REJECTED`。并发冲突后重新读取状态。材料经授权兑换短期访问凭据，禁止拼接公开文件地址。

## 作品与 AI

删除作品先 `POST /api/v1/content/works/{workId}/delete-code` 向绑定手机号发码，再 `DELETE /api/v1/content/works/{workId}`，JSON 请求体为 `{"code":"验证码"}`。服务端检查归属和交易关联。验证时覆盖错误验证码、重复提交和已有交易的作品。

以下路径相对 `/api/v1/content/ai`，实现在 `AppAiController`。

| 操作 | 请求 |
| --- | --- |
| 创建后台蓝图任务 | `POST /blueprint/jobs` |
| 恢复任务或查询进度 | `GET /blueprint/jobs`、`GET /blueprint/jobs/{sessionId}` |
| 读取蓝图并确认 | `GET /blueprint/{sessionId}`、`POST /blueprint/{sessionId}/confirm` |
| 保存媒体 | `PUT /blueprint/{sessionId}/media` 或 `PUT /works/{workId}/blueprint/media` |
| 流式生成 | POST 到 `/blueprint/stream`、`/blueprint/regenerate`、`/outline/stream`、`/chapter-draft/stream`、`/write/stream`、`/polish/stream` 或 `/storyboard/stream` |

SSE 客户端接收 `text/event-stream`，按事件边界解析 `data`，拼接 `delta`，处理 `error` 和 `done`。连接关闭前未收到完成标记时按中断处理。代理需及时转发增量。后台任务断线后先查询原会话，避免重复创建。

## 交易

- [管理端个人收益查询](2026-11-02-admin-personal-income.md)
- [买方版权材料](2026-11-02-enterprise-buyer-copyright.md)
