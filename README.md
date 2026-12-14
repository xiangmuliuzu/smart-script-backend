# 剧云策后端

JDK 17、Spring Boot 4.1.0、Maven 多模块工程。版本和模块清单见 [pom.xml](pom.xml)。`ruoyi-admin` 提供启动入口和管理接口，`smartscript-user` 管理用户与认证，`smartscript-content` 管理作品和 AI 创作，`smartscript-trade` 处理交易与交割，`smartscript-review` 负责审核。

## 配置本地环境

准备 Maven、MySQL 8.x 及其命令行客户端、Redis。从仓库根目录启动，参考 [.env.example](.env.example) 创建私有 `.env.local`。Spring 会加载当前目录和上一级的同名文件。检查 [application.yml](ruoyi-admin/src/main/resources/application.yml) 和 [数据源配置](ruoyi-admin/src/main/resources/application-druid.yml)。

**先显式设置本机数据库地址。** 数据源配置包含内网默认地址，初始化脚本和 Java 进程分别读取连接参数，运行前确认两者指向同一个开发库。

| 配置 | 用途 |
| --- | --- |
| `DB_URL` | 例如 `jdbc:mysql://127.0.0.1:3306/smartscript_dev?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai` |
| `DB_USERNAME`、`DB_PASSWORD` | 运行时数据库账号和密码 |
| `REDIS_HOST`、`REDIS_PORT`、`REDIS_DATABASE`、`REDIS_PASSWORD` | 本机默认 `localhost:6379`、库 `0`。多个环境注意隔离缓存 |
| `TOKEN_SECRET` | 若依和 App 登录共用。使用至少 32 字符的随机密钥，启动检查会拒绝已知弱值 |
| `TOKEN_EXPIRE_MINUTES`、`APP_TOKEN_EXPIRE_MINUTES` | 管理端默认 30 分钟，App 默认 10080 分钟 |
| `APP_REDIS_KEY_PREFIX`、`APP_AUTH_MAX_DEVICES` | 按环境设置认证缓存前缀，普通用户默认最多保留 3 个登录会话 |
| `APP_AUTH_ENV`、`SMS_PROVIDER`、`APP_SMS_MOCK_CODE` | 本机测试可用 `local` 和 `mock`，固定码由服务端配置。真实短信需配置服务商、签名和模板 |
| `APP_AUTH_EMAIL_USERNAME`、`APP_AUTH_EMAIL_PASSWORD` | 邮箱验证码的发信账号和 SMTP 授权码 |
| `RUOYI_PROFILE`、`APP_ADMIN_MATERIAL_STORAGE_PATH` | 公开目录默认 `uploadPath`。私有材料请显式设置独立可写绝对路径，放在公开目录之外 |

## 初始化和升级

先备份已有库。脚本根据 [步骤清单](scripts/db/init-steps.txt) 执行 [全量 SQL](sql/smartscript_full_init.sql)。已有库也可能更新菜单、权限或历史数据。不要逐个执行 [归档 SQL](sql/_archive/README.md)，测试数据另见 `scripts/db/seed-steps.txt`。

在终端单独提供 `DB_PASSWORD`。以下命令只检查连接和库状态。确认目标及备份后去掉 `-DryRun` 或 `--dry-run` 执行。

```powershell
.\scripts\db\init-database.ps1 -h 127.0.0.1 -P 3306 -d smartscript_dev -u root -DryRun
```

```bash
./scripts/db/init-database.sh -h 127.0.0.1 -P 3306 -d smartscript_dev -u root --dry-run
```

找不到 mysql 时通过 `-MysqlBin` 或 `--mysql` 指定客户端。初始化后检查脚本退出状态和目标库表结构，部署前更换种子账号口令。

## 构建与启动

```powershell
mvn.cmd clean verify
java -jar ruoyi-admin/target/ruoyi-admin.jar
```

在另一终端请求 `curl.exe -i http://127.0.0.1:8080/captchaImage`，确认返回后端响应。该检查只覆盖验证码入口。登录、授权、任务及文件上传需要各自验证。

## 联调与存储

- [跨端接口](docs/contracts/README.md)涵盖登录、实名、作品删除、蓝图、流式生成、收益和版权材料。
- [MinIO 配置与迁移](docs/minio-storage.md)说明共享文件与本地缓存。未启用时请持久化本地目录。网关保留 `/profile/` 路径，避免媒体请求返回前端 HTML。
- [支付宝沙箱](docs/alipay-sandbox.md)说明独立测试环境和支付验证边界。
