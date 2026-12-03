# 视频按分镜生成、按作品归入合集：设计

日期：2026-12-02
涉及仓库：`smart-script-backend`、`smart-script-web-user`、`smart-script-web`

## 1. 目标

把现有「选择章节 → 一章一集 → 整部视频提交审核」的成片模型，改成：

1. **一次生成只选一个分镜**，生成一条视频。
2. **同一作品的视频自动归入一个合集**；合集是展示与分组容器，不需要单独创建。
3. 创作端**不再出现「第几集」「集数」**。
4. 合集详情页的结构与「作品详情页」一致：顶部作品信息卡 + 目录表格 + 右侧信息栏。
5. 审核与发布**以每条视频为单位单独进行**（用户已确认「单独审核」）。

## 2. 非目标

- 不做真实视频上传、转码、播放与文件大小统计（与上一期一致）。
- 不改分镜本身的生成、审核、试读逻辑。
- 不做合集层面的审核、发布、下架。
- 不删除历史表与历史数据。

## 3. 现状与影响面

当前实现（需改动）：

| 位置 | 现状 |
| --- | --- |
| `AppWorkVideoServiceImpl#createVideo` | 入参 `workId + chapterIds`，按章节建集，写 `sys_work_video_episode` |
| `AppWorkVideoServiceImpl#syncVideo` | 按集来源章节重建分集 |
| `AppWorkVideoServiceImpl#buildDetail` | 返回 `episodes` 列表 |
| `SysWorkVideoMapper.xml` | 列表按单条「整部视频」返回，含 `episode_count` |
| `ReviewRecordMapper.xml` | 视频审核列表联查并展示 `episode_count` |
| `ReviewWorkContentMapper.xml` | 视频审核内容返回分集表和整部作品的全部分镜 |
| `smart-script-web-user` 视频列表/详情/创建 | 卡片显示「N 集」，详情有「集数」页签与集号列，创建按章节多选 |
| `smart-script-web` 审核工作台 | 视频页签有「集数」列；详情展示分集表 |

## 4. 方案对比

### 方案 A：新建 `sys_work_video_collection` 实体表（放弃）

一个作品一条合集记录，视频挂 `collection_id`。合集可单独命名、换封面，扩展性最好。
放弃原因：当前需求里合集的标题、封面、简介都来自作品本身，独立命名没有使用场景；
多一张表就多一套创建、查询、软删、同步逻辑，属于为假设需求付费。

### 方案 B：合集是「按作品分组」的视图，不建表（采用）

`sys_work_video` 的每一行就是一条生成的视频，新增 `source_storyboard_id`、`source_chapter_id`。
合集 = 同一 `work_id` 下未删除的视频集合，列表与详情按 `work_id` 聚合。合集页面的作品名、
封面、简介直接取 `sys_work`，和作品详情页天然一致。

- 改动最小，不需要新聚合与新的生命周期。
- 作品改名、换封面后合集自动跟随，符合「就跟作品详情那种一样」。
- 代价：合集不能独立命名。当前没有这个需求，若以后需要再加实体表。

### 方案 C：视频仍是合集，另建 `sys_work_video_clip`（放弃）

保留 `sys_work_video` 当合集、新增片段表。放弃原因：审核记录的目标类型 `video` 指向
`sys_work_video.video_id`，按条审核就必须把审核目标改成片段，审核模块、PC 工作台、
回写处理器都要换目标类型；同时合集的审核状态会变成无意义字段。

## 5. 数据模型

### 5.1 `sys_work_video`（一行 = 一条生成的视频）

新增：

| 列 | 类型 | 说明 |
| --- | --- | --- |
| `source_storyboard_id` | bigint NULL | 来源分镜 ID |
| `source_chapter_id` | bigint NULL | 来源分镜所属章节，冗余用于展示与筛选 |

新增索引：`idx_work_storyboard (work_id, source_storyboard_id)`。

语义调整：

- `duration_seconds`：这一条视频的预计时长 = 分镜正文去标签后的字数 / 3.5，最少 5 秒。
- `title`：必填。创建时默认取章节标题（现有分镜没有独立标题，`sys_work_storyboard.title` 存的也是章节标题）；章节标题为空时取「分镜视频」。
- `episode_count`：**废弃**，代码不再读写（库中列保留，默认 0）。
- `total_size`：继续保留，本期不使用。
- `status` 与审核流程不变：`draft/reviewing/approved/revision/rejected/published/offline`，只是粒度从「整部」变成「一条」。

### 5.2 `sys_work_video_episode`（废弃）

代码中不再引用，表与历史数据保留。后续确认无价值后再单独提出清理，不在本次迁移里删表。

### 5.3 `sys_work_video_version`（沿用）

每次创建写 v1，每次同步写新版本。`manifest_json` 从「集列表」改为单条分镜快照：

```json
{
  "storyboardId": 123,
  "chapterId": 45,
  "chapterTitle": "第一章 雾港",
  "durationSeconds": 96
}
```

### 5.4 历史数据

- 已有 `sys_work_video` 行保留，`source_storyboard_id` 为空。
- 这类历史视频仍出现在合集里，标记「来源分镜未记录」；不能同步分镜，其余操作照常。
- 旧分集数据不再展示，也不迁移成多条视频（迁移会打乱审核记录与版本，收益低）。

## 6. 后端接口

### 6.1 合集

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/api/v1/content/video-collections` | 当前创作者的合集列表，参数 `keyword`、`status` |
| GET | `/api/v1/content/video-collections/{workId}` | 合集详情：作品摘要 + 该作品下全部视频 + 统计 |

列表行（按作品聚合）：

```text
workId, workTitle, cover, summary, wordCount,
videoCount, totalDurationSeconds, latestVideoTime,
draftCount, reviewingCount, publishedCount
```

- 只统计 `is_deleted = 0` 且作品未删除的视频；没有视频的作品不出现。
- `keyword` 匹配作品名或视频名；`status` 表示「合集内至少有一条该状态的视频」。

详情响应：

```text
collection: { workId, workTitle, cover, summary, chapterCount, storyboardCount,
              videoCount, totalDurationSeconds, latestVideoTime }
videos: [ { videoId, videoNo, title, summary, coverUrl, status, durationSeconds,
            sourceStoryboardId, sourceChapterId, sourceChapterNo, sourceChapterTitle,
            createTime, updateTime, publishedAt } ]
```

### 6.2 生成视频

`POST /api/v1/content/videos`

```json
{ "storyboardId": 123, "title": "可选", "summary": "可选" }
```

- 只要当前的 `storyboardId`，`workId` 由分镜反查，避免工作区与分镜不一致。
- 校验：分镜存在且未删除；分镜所属作品存在且 `author_id = 当前用户`；否则按现有口径返回
  「不存在」或「无权访问」。
- 找到该作品的合集（即按 `work_id` 归组），直接追加一条视频；合集不需要创建。
- 同一分镜允许重复生成多条视频；不做唯一约束。
- 标题为空时按 5.1 的默认规则补齐。
- 返回单条视频详情（见 6.3）。

### 6.3 单条视频

路径保持不变，响应结构调整：

- `GET /api/v1/content/videos/{videoId}`
- `PUT /api/v1/content/videos/{videoId}`
- `DELETE /api/v1/content/videos/{videoId}`
- `POST /api/v1/content/videos/{videoId}/sync`
- `POST /api/v1/content/videos/{videoId}/submit-review`
- `POST /api/v1/content/videos/{videoId}/publish`
- `POST /api/v1/content/videos/{videoId}/offline`
- `GET /api/v1/content/videos/{videoId}/review-records`

详情响应去掉 `episodes`，改为：

```text
video, storyboard, collection, versions, reviewRecords, work
```

`storyboard`：`storyboardId, chapterId, chapterNo, chapterTitle, content, wordCount, status`。
`collection`：`workId, workTitle, videoCount`，供详情页显示「所属合集」并跳转。

行为调整：

- `sync`：重新读取 `source_storyboard_id` 指向的分镜，刷新时长并写新版本；分镜不存在时报
  「来源分镜已删除，无法同步」；`source_storyboard_id` 为空的历史视频报
  「历史视频没有来源分镜，不能同步」。
- 其余状态流转、归属校验、审核记录逻辑不变。
- 删除仍拒绝 `reviewing`、`published`。

### 6.4 统计

`GET /api/v1/content/videos/stats` 保持按条统计：成片数（approved/published）、制作中
（draft/revision/rejected/offline）、待审核（reviewing）、总时长（所有未删除视频时长之和）。

## 7. 创作端页面

### 7.1 视频列表（合集列表）

`/works?module=videos`，页面标题与说明改为「创作 · 视频合集」。
每个作品一张卡：

- 作品封面/标题/简介；
- 「N 条视频 · 总时长 · 最近更新」；
- 状态小标签：草稿 / 审核中 / 已发布 各自条数（为 0 不显示）。

状态筛选与关键词保留；点击卡片进入合集详情。

### 7.2 合集详情（对齐作品详情页）

新增 `/works/{workId}/videos`：

- 顶部返回「← 返回视频合集」。
- Hero 卡：作品封面、`《作品名》`、作品状态标签、`短剧 ｜ N 条视频 ｜ 总时长 ｜ 最近更新`、简介；
  操作区「＋ 生成视频」。
- 「视频目录」表格：视频名称 / 来源分镜（`第 N 章 · 章节标题`，历史数据显示「来源分镜未记录」）/
  预计时长 / 审核状态 / 更新时间 / 操作（查看、删除草稿）。
- 右侧信息栏：
  - 合集信息：所属作品、章节数、分镜数、视频数、总时长；
  - 视频状态：草稿、审核中、已发布条数；
  - 说明：每条视频单独提交审核与发布。
- 空态：「这个作品还没有视频，选择一个分镜生成第一条。」

### 7.3 生成流程

`/works/videos/create` 仍为三步：

1. 选择剧本（不变）。
2. **选择分镜**：按章节列出分镜（现有模型每章最多一条分镜，即为该章的全部分镜内容），
   展示章节、章节标题、正文摘要、分镜审核状态；单选（radio），选好后底部提示
   「将在《作品名》的合集中新增 1 条视频」。
3. 确认生成：视频名称（默认按 5.1 规则带出）、简介；提交 `{ storyboardId, title, summary }`；
   成功后进入该视频详情页。

### 7.4 单条视频详情

`/works/videos/{videoId}`：

- 页签改为「分镜内容 / 人物信息 / 资产」，删除「集数」页签与集号。
- 分镜内容：来源章节、章节标题、分镜正文（只读）。
- 右侧栏：视频信息（编号、状态、预计时长、来源分镜、所属作品、创建/更新时间）、版本记录、审核记录。
- 操作按状态保留：同步分镜、提交审核、发布、下架、重新发布、删除；全部只作用于这一条视频。
- 人物出场统计只统计这一条来源分镜的正文，不再按章节范围过滤。

### 7.5 组件与工具

- 新增 `CollectionCard.vue`、`VideoCollection.vue`；`VideosPanel.vue` 改为合集列表。
- `VideoCard.vue` 不再使用则删除。
- `utils/video.js`：删除 `selectedChapterStoryboards`；人物统计直接用单条分镜。
- `api/creator.js`：新增 `listVideoCollections`、`getVideoCollection`；`createVideo` 改传 `storyboardId`。
- 路由新增 `works/:workId(\\d+)/videos`。

## 8. 审核端（PC）

- 审核工作台「视频审核」页签：删除「集数」列；列表仍按审核记录展示，一条记录对应一条视频。
- 详情面板视频块改为：
  - 视频名称、所属剧本、来源分镜（第 N 章 · 章节标题）、预计时长、简介；
  - 展示来源分镜正文（只这一条），不再展示分集表和整部作品的全部分镜。
- 后端：
  - `ReviewRecordMapper.xml` 去掉 `episode_count` 查询；`ReviewRecord.episodeCount` 字段与 PC 引用一并删除。
  - `ReviewWorkContentMapper.xml` 用 `source_storyboard_id` 查单条分镜；历史视频返回空内容并提示。
- 审核回写 `VideoReviewTargetHandler` 不变，仍按 `target_type = 'video'` 更新单条视频状态。

## 9. 迁移

新增幂等脚本 `sql/migrations/b/B_20261202_002__video_collection.sql`：

1. `sys_work_video` 增加 `source_storyboard_id`、`source_chapter_id`；
2. 增加索引 `idx_work_storyboard`；
3. 同步更新 `sql/smartscript_full_init.sql` 中的建表语句；
4. 不删表、不删列、不清数据。

## 10. 测试计划

后端（TDD，先失败后通过）：

- 创建：只接受 `storyboardId`；分镜不属于当前用户作品时报错；标题默认规则；时长估算与 5 秒下限；
  同一分镜可重复生成；写入 v1 且 manifest 为单条分镜快照。
- 合集列表：按作品聚合计数、总时长、最近更新时间、关键词与状态筛选；无视频作品不出现。
- 合集详情：归属校验；视频按更新时间倒序；历史视频 `sourceStoryboardId` 为空。
- 同步：读取单条来源分镜；来源为空或已删除时报对应错误。
- 审核：单条提交/通过/驳回流转不变；详情返回单条分镜；审核列表不再查询集数。
- 控制器：新路由、请求体校验、错误码沿用现有约定。

前端：

- 创作端跑现有测试与构建，手动走通「合集列表 → 合集详情 → 选择分镜生成 → 单条详情 → 提交审核 → 发布/下架」。
- PC 跑现有测试与构建，手动核对视频审核列表无集数列、详情只显示来源分镜。

## 11. 已做出的决定（可被推翻）

1. 合集不建实体表，按 `work_id` 归组，展示信息取作品本身。
2. 同一分镜允许重复生成视频。
3. 审核与详情展示分镜**当前**内容；版本 manifest 保存生成时的快照。
4. 单条视频最少按 5 秒估算，不再沿用整章最少 30 秒。
5. 历史视频保留可见，来源分镜为空，不能同步。
6. 保留 `sys_work_video_episode` 表不删，代码不再引用。
7. 现有分镜是「每章一条」，因此选择分镜即选择某一章的完整分镜内容；分镜展示沿用章节标题。
8. 合集接口不返回题材：现有作品模型没有稳定的题材字段，作品详情页本身也回退为「未分类」。
