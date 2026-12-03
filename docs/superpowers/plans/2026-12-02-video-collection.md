# 视频按分镜生成、按作品归入合集 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把视频从「选多个章节生成一部、按集展示、整部审核」改成「一次选一个分镜生成一条视频、同一作品的视频自动归入合集、每条视频单独审核与发布」，创作端不再出现「第几集」。

**Architecture:** `sys_work_video` 的一行就是一条视频，新增 `source_storyboard_id` / `source_chapter_id`；合集不是实体表，而是按 `work_id` 聚合的视图，标题/封面/简介直接取 `sys_work`。审核目标类型仍是 `video`，指向单条视频，回写处理器不变。

**Tech Stack:** Java 17 · Spring Boot（RuoYi 派生）· MyBatis XML · MySQL 8 · Vue 3 `<script setup>` · Element Plus · Vite · JUnit 5 + Mockito

**Spec:** `docs/superpowers/specs/2026-12-02-video-collection-design.md`

## Global Constraints

- 归属只取当前登录用户：后端一律用 `IdentityProvider.currentUserId()`，请求体不得出现 `userId` / `ownerId`；无权访问返回 404 语义，不泄露字段。
- 所有权校验口径：作品 `author_id == ownerId`；视频 `owner_id == ownerId`。
- 不改 `.env.local`、`.idea/workspace.xml`，任何步骤都不得打印、写入或记忆数据库密码。
- 不提交 commit、不推送、不切分支：用户未要求。所有改动留在当前工作区。
- 数据库方言 MySQL 8：不支持 `ALTER TABLE ... ADD COLUMN IF NOT EXISTS`，迁移必须用 `information_schema` 判断 + `PREPARE/EXECUTE/DEALLOCATE`。
- 时长：分镜正文去 HTML 标签与空白后字数 ÷ 3.5，四舍五入，最少 **5** 秒。
- 默认标题：请求标题 trim 后为空 → 章节标题；章节标题也为空 → `分镜视频`。
- 创作端与 PC 端文案中不得出现「集」「第几集」「集数」；历史视频统一显示「来源分镜未记录」。
- 前端复用现有纸墨/衬线视觉与 `LoadState`、`WorkPager`、`useWorkPageSize`、`friendly-error.js`；不新增 UI 依赖。
- 测试命令（在 `smart-script-backend` 根目录）：
  - `MVN=~/.m2/wrapper/dists/apache-maven-3.9.11-bin/6mqf5t809d9geo83kj4ttckcbc/apache-maven-3.9.11/bin/mvn`
  - `JAVA_HOME='C:\Program Files\JetBrains\IntelliJ IDEA 2024.1.2\jbr'`
  - 单类：`"$MVN" -pl smartscript-content -am test -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false -q`
  - 审核模块同理，`-pl smartscript-review -am`。

## Review Focus

1. **历史视频（`source_storyboard_id` 为 NULL）**：详情、审核内容、同步都不能 NPE；详情 `storyboard` 为 null，同步报「历史视频没有来源分镜，不能同步」，审核面板提示「来源分镜未记录」。
2. **分镜生成后被删除**：同步报「来源分镜已删除，无法同步」；详情 `storyboard` 为 null；合集里这条视频仍可见、仍可删除。
3. **同一分镜重复生成**：允许，且合集计数、总时长、列表排序都按条累加，不受唯一约束影响。
4. **合集筛选不能丢计数**：`keyword` / `status` 必须作用在分组后（HAVING），否则 `videoCount`、总时长会只统计匹配行。
5. **越权探测**：别人的 `workId` 合集详情返回 404 语义；用别人的 `storyboardId` 生成视频返回 404 语义；响应中不出现作品标题等字段。
6. **空正文 / 极短分镜**：时长落到 5 秒下限，不出现 0 或负数。
7. **manifest 转义**：章节标题含引号、反斜杠时 `manifest_json` 仍是合法 JSON。

---

### Task 1: 数据库迁移与全量建表同步

**Files:**
- Create: `sql/migrations/b/B_20261202_002__video_collection.sql`
- Modify: `sql/smartscript_full_init.sql`（`sys_work_video` 建表段，约 4501-4558 行）

**Interfaces:**
- Produces: `sys_work_video.source_storyboard_id bigint NULL`、`sys_work_video.source_chapter_id bigint NULL`、索引 `idx_work_storyboard (work_id, source_storyboard_id)`。

- [ ] **Step 1: 写迁移脚本**

脚本结构：

```sql
-- 视频合集：一条视频记录来源分镜与来源章节；可重复执行。
SET @fail = 0;

-- 1) source_storyboard_id
SET @exists = (SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'source_storyboard_id');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD COLUMN source_storyboard_id bigint NULL COMMENT ''来源分镜ID'' AFTER work_id',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.COLUMNS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND COLUMN_NAME = 'source_storyboard_id') = 1, 0, 1);

-- 2) source_chapter_id（同样三段：判断、ALTER、校验）
--    位置 AFTER source_storyboard_id，注释 '来源章节ID'

-- 3) idx_work_storyboard
SET @exists = (SELECT COUNT(1) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND INDEX_NAME = 'idx_work_storyboard');
SET @sql = IF(@exists = 0,
  'ALTER TABLE sys_work_video ADD INDEX idx_work_storyboard (work_id, source_storyboard_id)',
  'SELECT 1');
PREPARE stmt FROM @sql; EXECUTE stmt; DEALLOCATE PREPARE stmt;
SET @fail = @fail + IF((SELECT COUNT(1) FROM information_schema.STATISTICS
  WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'sys_work_video'
    AND INDEX_NAME = 'idx_work_storyboard') = 1, 0, 1);

SELECT IF(@fail = 0, 'PASS', 'FAIL') AS result;
```

- [ ] **Step 2: 更新全量初始化脚本**

在 `sql/smartscript_full_init.sql` 的 `sys_work_video` 建表中，`work_id` 之后加：

```sql
  `source_storyboard_id` bigint DEFAULT NULL COMMENT '来源分镜ID',
  `source_chapter_id` bigint DEFAULT NULL COMMENT '来源章节ID',
```

并在 `KEY idx_work (work_id)` 后加：

```sql
  KEY `idx_work_storyboard` (`work_id`,`source_storyboard_id`) USING BTREE,
```

- [ ] **Step 3: 在 P06 执行迁移并验证**

用 `.env.local` 中的 `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` 执行（只引用变量，不打印密码）：

```bash
cd smart-script-backend
set -a; . ./.env.local; set +a
hostport=${DB_URL#jdbc:mysql://}; hostport=${hostport%%/*}
db=${DB_URL#*//*/}; db=${db%%\?*}
host=${hostport%%:*}; port=${hostport##*:}
MYSQL_PWD="$DB_PASSWORD" mysql -h "$host" -P "$port" -u "$DB_USERNAME" "$db" \
  < sql/migrations/b/B_20261202_002__video_collection.sql
```

Expected: 最后一行 `result` 为 `PASS`。若本机无 `mysql` 客户端，把同一文件通过 stdin 送入 P06 的 MySQL 容器，输出仍须为 `PASS`。

- [ ] **Step 4: 重复执行一次**

再跑同一命令，Expected: 仍为 `PASS`，无 `Duplicate column` / `Duplicate key` 报错。

---

### Task 2: 按单个分镜生成视频 + 单条详情

**Files:**
- Modify: `smartscript-content/src/main/java/com/smartscript/platform/content/domain/SysWorkVideo.java`
- Modify: `smartscript-content/src/main/java/com/smartscript/platform/content/dto/AppWorkVideoCreateDto.java`
- Modify: `smartscript-content/src/main/java/com/smartscript/platform/content/mapper/SysWorkVideoMapper.java`
- Modify: `smartscript-content/src/main/resources/mapper/content/SysWorkVideoMapper.xml`
- Modify: `smartscript-content/src/main/java/com/smartscript/platform/content/service/impl/AppWorkVideoServiceImpl.java`
- Test: `smartscript-content/src/test/java/com/smartscript/platform/content/service/AppWorkVideoServiceQueryTest.java`

**Interfaces:**
- Consumes: `SysWorkStoryboardMapper.selectById(Long)`（已过滤 `is_deleted = 0`，不返回 `isDeleted`）；`SysWorkChapterMapper.selectChapterDetail(Long)`；`SysContentWorkMapper.selectWorkById(Long)`。
- Produces:
  - `SysWorkVideo.getSourceStoryboardId(): Long` / `getSourceChapterId(): Long`；删除 `getEpisodeCount()`。
  - `AppWorkVideoCreateDto.getStoryboardId(): Long`；删除 `getWorkId()` / `getChapterIds()`。
  - `createVideo(Long ownerId, AppWorkVideoCreateDto form): Map<String,Object>` 返回 `video, storyboard, collection, versions, reviewRecords, work`。
  - 常量 `MIN_VIDEO_SECONDS = 5`。

- [ ] **Step 1: 重写 `AppWorkVideoServiceQueryTest` 的创建用例（先失败）**

替换文件中的创建相关测试，保留 `list_`、`stats_`、`detail_非本人` 用例（`detail_` 断言改为新结构）。新用例与断言：

```java
@Test
void create_按分镜生成单条视频并写v1版本() {
    SysWork work = work(3L, 7L);
    when(workMapper.selectWorkById(3L)).thenReturn(work);
    SysWorkStoryboard shot = storyboard(55L, 3L, 11L, "第一章", "字".repeat(70));
    when(storyboardMapper.selectById(55L)).thenReturn(shot);
    when(chapterMapper.selectChapterDetail(11L)).thenReturn(chapter(11L, 1, "第一章"));
    when(videoMapper.countByNoPrefix(anyString())).thenReturn(0);
    doAnswer(inv -> { ((SysWorkVideo) inv.getArgument(0)).setVideoId(100L); return 1; })
        .when(videoMapper).insertVideo(any());
    stubDetailMappers();

    AppWorkVideoCreateDto form = new AppWorkVideoCreateDto();
    form.setStoryboardId(55L);

    service.createVideo(7L, form);

    ArgumentCaptor<SysWorkVideo> captor = ArgumentCaptor.forClass(SysWorkVideo.class);
    verify(videoMapper).insertVideo(captor.capture());
    SysWorkVideo saved = captor.getValue();
    assertEquals(3L, saved.getWorkId());
    assertEquals(55L, saved.getSourceStoryboardId());
    assertEquals(11L, saved.getSourceChapterId());
    assertEquals("第一章", saved.getTitle());
    assertEquals(20, saved.getDurationSeconds());   // 70 / 3.5
    assertEquals("draft", saved.getStatus());

    ArgumentCaptor<SysWorkVideoVersion> version = ArgumentCaptor.forClass(SysWorkVideoVersion.class);
    verify(versionMapper).insertVersion(version.capture());
    assertEquals("{\"storyboardId\":55,\"chapterId\":11,\"chapterTitle\":\"第一章\",\"durationSeconds\":20}",
        version.getValue().getManifestJson());
    verifyNoInteractions(episodeMapper);
}

@Test
void create_时长最少5秒() { /* content "七字" → durationSeconds == 5 */ }

@Test
void create_标题为空时用章节标题() { /* form.title "  " → saved.getTitle() == "第一章" */ }

@Test
void create_章节标题为空时标题为分镜视频() { /* chapter title null → "分镜视频" */ }

@Test
void create_未选择分镜抛IllegalArgumentException() {
    assertEquals("请选择分镜", assertThrows(IllegalArgumentException.class,
        () -> service.createVideo(7L, new AppWorkVideoCreateDto())).getMessage());
}

@Test
void create_分镜不存在抛IllegalArgumentException() { /* selectById → null，消息 "分镜不存在" */ }

@Test
void create_分镜不属于本人作品抛SecurityException() { /* work.authorId 99 → SecurityException */ }

@Test
void create_同一分镜可重复生成() { /* 连续调用两次，verify(insertVideo, times(2)) 且不抛异常 */ }

@Test
void create_章节标题含引号时manifest仍是合法JSON() {
    // chapterTitle = "第一章 \"雾港\""，取出 manifestJson 用 ObjectMapper.readTree 解析，
    // 断言 chapterTitle 原样、storyboardId == 55
}

@Test
void detail_返回视频单条分镜合集版本审核记录与关联剧本() {
    // 断言 detail 含 video/storyboard/collection/versions/reviewRecords/work，
    // 且不含 "episodes"；storyboard.chapterNo == 1、content 原样、collection.videoCount == 2
}

@Test
void detail_历史视频没有来源分镜时storyboard为null() { /* video.sourceStoryboardId null */ }

@Test
void detail_来源分镜已删除时storyboard为null() {
    // sourceStoryboardId = 55，storyboardMapper.selectById(55) → null
}
```

测试辅助方法：

```java
private static SysWorkStoryboard storyboard(long id, long workId, long chapterId, String title, String content) {
    SysWorkStoryboard s = new SysWorkStoryboard();
    s.setStoryboardId(id); s.setWorkId(workId); s.setChapterId(chapterId);
    s.setChapterTitle(title); s.setContent(content); s.setWordCount(content.length());
    return s;
}
```

`stubDetailMappers()` 需要按新结构打桩：`videoMapper.selectVideoRowById`、`videoMapper.selectCollectionSummary(3L)`（返回含 `workId/workTitle/videoCount` 的 Map）、`storyboardMapper.selectById(55L)`、`chapterMapper.selectChapterDetail(11L)`、`versionMapper.selectVersionRowsByVideoId`、`reviewRecordMapper.selectByTarget`。

- [ ] **Step 2: 运行测试确认失败**

Run: `"$MVN" -pl smartscript-content -am test -Dtest=AppWorkVideoServiceQueryTest -Dsurefire.failIfNoSpecifiedTests=false -q`
Expected: 编译失败，`AppWorkVideoCreateDto` 没有 `setStoryboardId`、`getEpisodeCount` 仍被引用。

- [ ] **Step 3: 改实体与 DTO**

`SysWorkVideo`：
- 在 `workId` 后新增 `private Long sourceStoryboardId;`、`private Long sourceChapterId;` 及 getter/setter。
- 删除 `episodeCount` 字段、getter/setter、`toString` 中的 `episodeCount` 行。

`AppWorkVideoCreateDto`：删除 `workId`、`chapterIds`，新增 `private Long storyboardId;` 及 getter/setter。

- [ ] **Step 4: 改 Mapper 接口与 XML**

`SysWorkVideoMapper.java` 新增：

```java
/** 合集详情头：作品信息 + 章节数/分镜数/视频数/总时长/最近更新时间。 */
Map<String, Object> selectCollectionSummary(@Param("workId") Long workId);
```

XML：
- `resultMap` 增加 `sourceStoryboardId` / `sourceChapterId`，删除 `episodeCount`。
- `selectVideoColumns`、`selectVideoRowColumns` 增删对应列。
- `insertVideo` 增加两个 `<if>` 列与值；删除 `episodeCount` 的 `<if>`。
- `updateVideo` 删除 `episodeCount` 的 `<if>`。
- 新增 `selectCollectionSummary`：

```xml
<select id="selectCollectionSummary" resultType="java.util.Map">
  select w.work_id as workId, w.title as workTitle, w.cover as cover, w.summary as summary,
         w.word_count as wordCount,
         (select count(1) from sys_work_chapter c where c.work_id = w.work_id) as chapterCount,
         (select count(1) from sys_work_storyboard s
            where s.work_id = w.work_id and s.is_deleted = 0) as storyboardCount,
         (select count(1) from sys_work_video v
            where v.work_id = w.work_id and v.is_deleted = 0) as videoCount,
         (select coalesce(sum(v.duration_seconds), 0) from sys_work_video v
            where v.work_id = w.work_id and v.is_deleted = 0) as totalDurationSeconds,
         (select max(v.update_time) from sys_work_video v
            where v.work_id = w.work_id and v.is_deleted = 0) as latestVideoTime
  from sys_work w
  where w.work_id = #{workId} and w.is_deleted = 0
</select>
```

- [ ] **Step 5: 改 `AppWorkVideoServiceImpl` 的创建与详情**

- 删除 `episodeMapper` 依赖与 `SysWorkVideoEpisode` / `SysWorkChapter` 列表相关 import（`SysWorkChapter` 保留用于 `selectChapterDetail`）。
- `MIN_EPISODE_SECONDS` → `MIN_VIDEO_SECONDS = 5`。
- `createVideo`：

```java
if (form == null || form.getStoryboardId() == null) {
    throw new IllegalArgumentException("请选择分镜");
}
SysWorkStoryboard shot = storyboardMapper.selectById(form.getStoryboardId());
if (shot == null) {
    throw new IllegalArgumentException("分镜不存在");
}
SysWork work = requireOwnWork(ownerId, shot.getWorkId());
SysWorkChapter chapter = chapterMapper.selectChapterDetail(shot.getChapterId());
String title = form.getTitle() == null ? "" : form.getTitle().trim();
if (title.isEmpty()) {
    title = chapter == null || chapter.getChapterTitle() == null
            ? "" : chapter.getChapterTitle().trim();
}
if (title.isEmpty()) {
    title = "分镜视频";
}
int duration = Math.max(MIN_VIDEO_SECONDS, estimateSeconds(shot.getContent()));
// insert: videoNo / workId / ownerId / sourceStoryboardId / sourceChapterId /
//         title / summary / status=draft / durationSeconds / isDeleted=0
// writeVersion(videoId, ownerId, shot, duration, "按分镜生成")
// patch currentVersionId，updateVideo
return buildDetail(video);
```

- `writeVersion` 签名改为 `writeVersion(Long videoId, Long creatorId, SysWorkStoryboard shot, int duration, String note)`，写入单对象：

```java
Map<String, Object> manifest = new LinkedHashMap<>();
manifest.put("storyboardId", shot.getStoryboardId());
manifest.put("chapterId", shot.getChapterId());
manifest.put("chapterTitle", shot.getChapterTitle());
manifest.put("durationSeconds", duration);
version.setManifestJson(objectMapper.writeValueAsString(manifest));
```

- `buildDetail`：

```java
data.put("video", videoMapper.selectVideoRowById(videoId));
data.put("storyboard", storyboardDetail(video));
data.put("collection", collectionSummary(video.getWorkId()));
data.put("versions", versionMapper.selectVersionRowsByVideoId(videoId));
data.put("reviewRecords", mapReviewRecords(videoId));
data.put("work", workSummary(video.getWorkId()));
```

`storyboardDetail`：`sourceStoryboardId == null` → null；`storyboardMapper.selectById` 为 null → null；否则按 `storyboardId, chapterId, chapterNo, chapterTitle, content, wordCount, status` 组 Map，`chapterNo` 取 `chapterMapper.selectChapterDetail(chapterId).getChapterNo()`。

`collectionSummary`：`videoMapper.selectCollectionSummary(workId)` 取出并只放 `workId, workTitle, videoCount` 三个键；workId 为 null 时返回 null。

`estimateSeconds` 保持现实现（去标签、去空白、`/ 3.5` 四舍五入）。

- [ ] **Step 6: 运行测试确认通过**

Run: 同 Step 2。
Expected: `AppWorkVideoServiceQueryTest` 全部通过。

- [ ] **Step 7: 编译主代码**

Run: `"$MVN" -pl smartscript-content -am compile -Dmaven.test.skip=true -q`
Expected: 编译通过。测试编译此时会因生命周期/审核测试仍引用已删除的 `episodeCount` 而失败，这是 Task 3 的改写范围。

---

### Task 3: 同步、提交审核与生命周期改到单条分镜

**Files:**
- Modify: `smartscript-content/src/main/java/com/smartscript/platform/content/service/impl/AppWorkVideoServiceImpl.java`
- Test: `smartscript-content/src/test/java/com/smartscript/platform/content/service/AppWorkVideoServiceLifecycleTest.java`
- Test: `smartscript-content/src/test/java/com/smartscript/platform/content/service/AppWorkVideoServiceReviewTest.java`

**Interfaces:**
- Consumes: Task 2 的 `writeVersion(videoId, creatorId, shot, duration, note)`、`MIN_VIDEO_SECONDS`。
- Produces: `syncVideo` 只读 `source_storyboard_id`；`submitReview` 不再要求分集。

- [ ] **Step 1: 重写生命周期测试（先失败）**

删除分集相关桩与断言，改为：

```java
@Test
void sync_审核中禁止() {
    // video.status = "reviewing" → IllegalStateException "审核中，不能同步分镜"
}

@Test
void sync_历史视频没有来源分镜时报错() {
    // video.sourceStoryboardId = null → "历史视频没有来源分镜，不能同步"
}

@Test
void sync_来源分镜已删除时报错() {
    // sourceStoryboardId = 55，storyboardMapper.selectById(55) → null
    // → "来源分镜已删除，无法同步"
}

@Test
void sync_刷新时长并写入新版本() {
    // 分镜 content "字".repeat(35) → duration 10
    // verify versionMapper.insertVersion：versionNo = 2、note "分镜同步"、
    // manifestJson 含 "storyboardId":55 与 "durationSeconds":10
    // ArgumentCaptor<SysWorkVideo> 的 patch：durationSeconds 10、currentVersionId 已设置
    // verifyNoInteractions(episodeMapper)
}

@Test
void update_只改标题与简介() { /* 原用例保留，去掉 episodeCount 断言 */ }

@Test
void delete_审核中或已发布拒绝() { /* 原用例保留 */ }

@Test
void publish_审核通过后可发布且已下架可重新发布() { /* 原用例保留 */ }

@Test
void offline_仅已发布可下架() { /* 原用例保留 */ }
```

- [ ] **Step 2: 运行确认失败**

Run: `"$MVN" -pl smartscript-content -am test -Dtest=AppWorkVideoServiceLifecycleTest -Dsurefire.failIfNoSpecifiedTests=false -q`
Expected: 失败于 `sync_历史视频没有来源分镜时报错`（当前实现会去读分集）。

- [ ] **Step 3: 实现 sync**

```java
if ("approved".equals(status) || "published".equals(status)) {
    throw new IllegalStateException("审核通过后不能同步分镜，请先下架");
}
if (!Set.of("draft", "revision", "rejected", "offline").contains(status)) {
    throw new IllegalStateException("审核中，不能同步分镜");
}
if (video.getSourceStoryboardId() == null) {
    throw new IllegalStateException("历史视频没有来源分镜，不能同步");
}
SysWorkStoryboard shot = storyboardMapper.selectById(video.getSourceStoryboardId());
if (shot == null) {
    throw new IllegalStateException("来源分镜已删除，无法同步");
}
int duration = Math.max(MIN_VIDEO_SECONDS, estimateSeconds(shot.getContent()));
SysWorkVideoVersion version = writeVersion(videoId, ownerId, shot, duration, "分镜同步");
// patch durationSeconds / currentVersionId，updateVideo
return getVideoDetail(ownerId, videoId);
```

删除所有 `episodeMapper` 调用、`buildEpisodes`、`Comparator` / `Collectors` / `LinkedHashSet` 等不再使用的 import。

- [ ] **Step 4: 提交审核去掉分集校验并重写审核测试**

`submitReview` 删除：

```java
if (episodeMapper.selectEpisodesByVideoId(videoId).isEmpty()) {
    throw new IllegalStateException("视频还没有集，不能提交审核");
}
```

`AppWorkVideoServiceReviewTest` 删除 `episodeMapper` mock 与打桩；保留「非本人 / 状态不允许 / 重复提交 / 正常写入审核记录」用例；新增：

```java
@Test
void submitReview_没有分集也能提交() {
    // status draft、countPendingByTarget 0、updateStatusIfSubmittable 1
    // → 返回 reviewId，verify reviewRecordMapper.insertRecord
}
```

- [ ] **Step 5: 运行两个测试类**

Run: `"$MVN" -pl smartscript-content -am test -Dtest='AppWorkVideoServiceLifecycleTest,AppWorkVideoServiceReviewTest' -Dsurefire.failIfNoSpecifiedTests=false -q`
Expected: 全部通过。

- [ ] **Step 6: 全模块测试**

Run: `"$MVN" -pl smartscript-content -am test -q`
Expected: 全部通过（content 基线 364 个用例，数量会因改写变化，须 0 失败）。

---

### Task 4: 合集列表 / 合集详情 / 统计口径

**Files:**
- Create: `smartscript-content/src/main/java/com/smartscript/platform/content/controller/app/AppVideoCollectionController.java`
- Modify: `smartscript-content/src/main/java/com/smartscript/platform/content/service/IAppWorkVideoService.java`
- Modify: `smartscript-content/src/main/java/com/smartscript/platform/content/service/impl/AppWorkVideoServiceImpl.java`
- Modify: `smartscript-content/src/main/java/com/smartscript/platform/content/mapper/SysWorkVideoMapper.java`
- Modify: `smartscript-content/src/main/resources/mapper/content/SysWorkVideoMapper.xml`
- Test: `smartscript-content/src/test/java/com/smartscript/platform/content/service/AppWorkVideoServiceQueryTest.java`

**Interfaces:**
- Produces:
  - `List<Map<String,Object>> listCollections(Long ownerId, String keyword, String status)`
  - `Map<String,Object> getCollectionDetail(Long ownerId, Long workId)`
  - `GET /api/v1/content/video-collections`、`GET /api/v1/content/video-collections/{workId}`
  - Mapper：`selectCollectionRows(ownerId, keyword, status)`、`selectCollectionVideos(workId)`。

- [ ] **Step 1: 写失败测试**

在 `AppWorkVideoServiceQueryTest` 增加：

```java
@Test
void collections_把关键词与状态原样传Mapper() {
    when(videoMapper.selectCollectionRows(7L, "长夜", "draft")).thenReturn(List.of());
    assertTrue(service.listCollections(7L, "长夜", "draft").isEmpty());
    verify(videoMapper).selectCollectionRows(7L, "长夜", "draft");
}

@Test
void collectionDetail_返回作品头与该作品全部视频() {
    SysWork work = work(3L, 7L);
    when(workMapper.selectWorkById(3L)).thenReturn(work);
    Map<String, Object> head = Map.of("workId", 3L, "videoCount", 2);
    when(videoMapper.selectCollectionSummary(3L)).thenReturn(head);
    when(videoMapper.selectCollectionVideos(3L)).thenReturn(List.of(Map.of("videoId", 1L)));
    Map<String, Object> detail = service.getCollectionDetail(7L, 3L);
    assertEquals(head, detail.get("collection"));
    assertEquals(1, ((List<?>) detail.get("videos")).size());
}

@Test
void collectionDetail_非本人作品抛SecurityException() {
    when(workMapper.selectWorkById(3L)).thenReturn(work(3L, 99L));
    assertThrows(SecurityException.class, () -> service.getCollectionDetail(7L, 3L));
}
```

- [ ] **Step 2: 运行确认失败**

Run: `"$MVN" -pl smartscript-content -am test -Dtest=AppWorkVideoServiceQueryTest -Dsurefire.failIfNoSpecifiedTests=false -q`
Expected: 编译失败，`listCollections` 不存在。

- [ ] **Step 3: 加 Mapper 查询**

`SysWorkVideoMapper.java`：

```java
List<Map<String, Object>> selectCollectionRows(@Param("ownerId") Long ownerId,
                                               @Param("keyword") String keyword,
                                               @Param("status") String status);
List<Map<String, Object>> selectCollectionVideos(@Param("workId") Long workId);
```

XML `selectCollectionRows`：以 `sys_work_video v join sys_work w` 聚合，`where v.owner_id = #{ownerId} and v.is_deleted = 0 and w.is_deleted = 0`，`group by w.work_id, w.title, w.cover, w.summary, w.word_count`。列：`workId, workTitle, cover, summary, wordCount, videoCount, totalDurationSeconds, latestVideoTime, draftCount, reviewingCount, publishedCount`。筛选放 `having`：

```xml
<if test="keyword != null and keyword != ''">
  and (w.title like concat('%', #{keyword}, '%')
       or sum(case when v.title like concat('%', #{keyword}, '%') then 1 else 0 end) &gt; 0)
</if>
<if test="status != null and status != ''">
  and sum(case when v.status = #{status}
       or (#{status} = 'revision' and v.status = 'rejected') then 1 else 0 end) &gt; 0
</if>
order by max(v.update_time) desc, w.work_id desc
```

XML `selectCollectionVideos`：

```sql
select v.video_id as videoId, v.video_no as videoNo, v.title as title, v.summary as summary,
       v.cover_url as coverUrl, v.status as status, v.duration_seconds as durationSeconds,
       v.source_storyboard_id as sourceStoryboardId, v.source_chapter_id as sourceChapterId,
       c.chapter_no as sourceChapterNo,
       coalesce(c.chapter_title, s.chapter_title) as sourceChapterTitle,
       v.create_time as createTime, v.update_time as updateTime, v.published_at as publishedAt
from sys_work_video v
left join sys_work_storyboard s on s.storyboard_id = v.source_storyboard_id and s.is_deleted = 0
left join sys_work_chapter c on c.chapter_id = v.source_chapter_id
where v.work_id = #{workId} and v.is_deleted = 0
order by v.update_time desc, v.video_id desc
```

- [ ] **Step 4: Service + 控制器**

`IAppWorkVideoService` 增加两个方法；实现：

```java
public List<Map<String, Object>> listCollections(Long ownerId, String keyword, String status) {
    return videoMapper.selectCollectionRows(ownerId, keyword, status);
}

public Map<String, Object> getCollectionDetail(Long ownerId, Long workId) {
    requireOwnWork(ownerId, workId);
    Map<String, Object> data = new LinkedHashMap<>();
    data.put("collection", videoMapper.selectCollectionSummary(workId));
    data.put("videos", videoMapper.selectCollectionVideos(workId));
    return data;
}
```

`AppVideoCollectionController` 复制 `AppWorkVideoController` 的鉴权与错误映射：`@PreAuthorize("@contentAuthorAccess.allowed()")`、`@RequestMapping("/api/v1/content/video-collections")`、`CODE_UNAUTHORIZED/BAD_REQUEST/NOT_FOUND`、`requireLogin()`；两个 GET；`SecurityException` → 404。

- [ ] **Step 5: 统计口径**

`selectStatistics` 改为：

```sql
coalesce(sum(case when v.status in ('approved','published') then 1 else 0 end), 0) as finishedCount,
coalesce(sum(case when v.status in ('draft','revision','rejected','offline') then 1 else 0 end), 0) as producingCount,
coalesce(sum(case when v.status = 'reviewing' then 1 else 0 end), 0) as reviewingCount,
coalesce(sum(v.duration_seconds), 0) as totalDurationSeconds
```

- [ ] **Step 6: 运行测试**

Run: `"$MVN" -pl smartscript-content -am test -q`
Expected: 全部通过。

- [ ] **Step 7: 跑一次真实接口冒烟（后端启动后）**

启动后端（沿用 IntelliJ 运行配置），用登录态调用：

```
GET /api/v1/content/video-collections
GET /api/v1/content/video-collections/{workId}
```

Expected: 列表按作品聚合；没有视频的作品不出现；详情 `videos` 按更新时间倒序，历史视频 `sourceStoryboardId` 为 null。

再在同一作品的合集里先准备 2 条视频（可重复用同一分镜生成），核对筛选没有破坏分组计数：

```
GET /api/v1/content/video-collections?keyword=<只命中其中一条视频的标题>
```

Expected: 该合集仍返回，且 `videoCount` 为 2、`totalDurationSeconds` 为两条之和（关键词只决定合集是否入选，不裁剪组内行）。

```
GET /api/v1/content/video-collections?status=draft
```

Expected: 只有至少一条草稿的合集出现，返回行的 `videoCount` 仍是该合集全部视频数。

---

### Task 5: 审核模块改为单条来源分镜

**Files:**
- Modify: `smartscript-review/src/main/java/com/smartscript/platform/review/service/ReviewService.java`
- Modify: `smartscript-review/src/main/java/com/smartscript/platform/review/mapper/ReviewWorkContentMapper.java`
- Modify: `smartscript-review/src/main/resources/mapper/ReviewWorkContentMapper.xml`
- Modify: `smartscript-review/src/main/resources/mapper/ReviewRecordMapper.xml`
- Modify: `smartscript-review/src/main/java/com/smartscript/platform/review/domain/ReviewRecord.java`
- Test: `smartscript-review/src/test/java/com/smartscript/platform/review/service/ReviewServiceVideoContentTest.java`

**Interfaces:**
- Produces: 视频审核内容 `{reviewId, targetType, video, storyboard}`；`storyboard` 为单条来源分镜 Map（含 `content` 已转纯文本），历史视频为 null。
- 删除：`ReviewWorkContentMapper.selectVideoEpisodes`、`selectVideoStoryboards`、`ReviewRecord.episodeCount`。

- [ ] **Step 1: 重写审核内容测试（先失败）**

```java
@Test
void selectReviewContent_video返回来源分镜() {
    // selectVideoContent → Map.of("videoId", 9L, "workId", 3L)
    // selectVideoStoryboard(9L) → Map.of("storyboardId", 55L, "chapterNo", 1,
    //     "chapterTitle", "第一章", "content", "<p>雨夜</p>")
    Map<String, Object> data = service.selectReviewContent(reviewId("video", 9L));
    assertNull(data.get("episodes"));
    assertEquals("雨夜", ((Map<?, ?>) data.get("storyboard")).get("content"));
}

@Test
void selectReviewContent_video历史视频storyboard为空() {
    when(mapper.selectVideoContent(9L)).thenReturn(Map.of("videoId", 9L));
    when(mapper.selectVideoStoryboard(9L)).thenReturn(null);
    assertNull(service.selectReviewContent(reviewId("video", 9L)).get("storyboard"));
}

@Test
void selectReviewContent_work仍走原分支() { /* 原用例保留 */ }
```

- [ ] **Step 2: 运行确认失败**

Run: `"$MVN" -pl smartscript-review -am test -Dtest=ReviewServiceVideoContentTest -Dsurefire.failIfNoSpecifiedTests=false -q`
Expected: 编译失败，`selectVideoStoryboard` 不存在。

- [ ] **Step 3: Mapper 与 XML**

`ReviewWorkContentMapper.java`：删除 `selectVideoEpisodes`、`selectVideoStoryboards`，新增：

```java
Map<String, Object> selectVideoStoryboard(@Param("videoId") Long videoId);
```

XML 新增：

```xml
<select id="selectVideoStoryboard" resultType="java.util.Map">
  select s.storyboard_id as storyboardId, s.chapter_id as chapterId,
         c.chapter_no as chapterNo,
         coalesce(s.chapter_title, c.chapter_title) as chapterTitle,
         s.content as content, s.word_count as wordCount, s.status as status
  from sys_work_video v
  join sys_work_storyboard s on s.storyboard_id = v.source_storyboard_id and s.is_deleted = 0
  left join sys_work_chapter c on c.chapter_id = s.chapter_id
  where v.video_id = #{videoId} and v.is_deleted = 0
</select>
```

`selectVideoContent`：删除 `v.episode_count AS episodeCount`，增加 `v.source_storyboard_id AS sourceStoryboardId`、`v.source_chapter_id AS sourceChapterId`。

`ReviewRecordMapper.xml`：删除 resultMap 的 `episodeCount` 与 `selectReviewRecordVo` 中的 `COALESCE(v.episode_count, 0) AS episode_count`。
`ReviewRecord.java`：删除 `episodeCount` 字段、getter、setter。

- [ ] **Step 4: ReviewService**

替换 71-93 行视频分支为：

```java
if ("video".equals(record.getTargetType())) {
    java.util.Map<String, Object> data = new java.util.LinkedHashMap<>();
    data.put("reviewId", reviewId);
    data.put("targetType", "video");
    data.put("video", reviewWorkContentMapper.selectVideoContent(record.getTargetId()));
    java.util.Map<String, Object> storyboard =
            reviewWorkContentMapper.selectVideoStoryboard(record.getTargetId());
    if (storyboard != null) {
        Object content = storyboard.get("content");
        if (content != null) {
            storyboard.put("content", ReviewContentText.plain(String.valueOf(content)));
        }
    }
    data.put("storyboard", storyboard);
    return data;
}
```

- [ ] **Step 5: 运行审核模块测试**

Run: `"$MVN" -pl smartscript-review -am test -q`
Expected: 全部通过。

---

### Task 6: 创作端合集列表、合集详情、按单分镜生成

**Files:**
- Modify: `smart-script-web-user/src/api/creator.js`
- Modify: `smart-script-web-user/src/routes/works.js`
- Modify: `smart-script-web-user/src/utils/video.js`
- Modify: `smart-script-web-user/src/views/works/VideosPanel.vue`
- Create: `smart-script-web-user/src/views/works/videos/CollectionCard.vue`
- Create: `smart-script-web-user/src/views/works/videos/VideoCollection.vue`
- Modify: `smart-script-web-user/src/views/works/videos/VideoCreate.vue`
- Modify: `smart-script-web-user/src/views/works/videos/VideoDetail.vue`
- Delete: `smart-script-web-user/src/views/works/videos/VideoCard.vue`（确认无引用后）

**Interfaces:**
- Consumes: Task 4 的合集接口；Task 2 的 `createVideo({storyboardId,title,summary})` 与详情结构 `video/storyboard/collection/versions/reviewRecords/work`。
- Produces: 路由 `/works/:workId(\d+)/videos`；API `listVideoCollections`、`getVideoCollection`。

- [ ] **Step 1: API**

```js
const collectionBase = '/api/v1/content/video-collections'
export const listVideoCollections = async params =>
  asList(await data(collectionBase + qs({ keyword: params?.keyword, status: params?.status })))
export const getVideoCollection = workId =>
  data(collectionBase + '/' + encodeURIComponent(workId))
export const createVideo = form => data(videoBase, {
  method: 'POST',
  body: { storyboardId: form.storyboardId, title: form.title, summary: form.summary }
})
```

- [ ] **Step 2: 路由**

在 `workChildren` 中 `videos/:videoId(\\d+)` 之后、`:id(\\d+)` 之前加：

```js
{ path: ':workId(\\d+)/videos', component: () => import('../views/works/videos/VideoCollection.vue'), meta: { title: '视频合集' } },
```

- [ ] **Step 3: 合集列表**

`VideosPanel.vue`：
- 标题/说明改「创作 · 视频合集」「一个作品一个合集，每条视频单独审核」。
- `load()` 调 `listVideoCollections({ keyword, status })`；保留 `getVideoStats()` 四项统计。
- `openCollection(row)` → `/works/${row.workId}/videos`。
- 卡片组件换 `CollectionCard`，列表为空文案「还没有视频合集，先从一部作品的分镜开始生成。」

`CollectionCard.vue` props `{ collection }`，结构复用 `VideoCard.vue` 的封面/印章样式：
- 封面 `collection.cover`，无封面用 `.script-cover` 回退；
- `《{{ collection.workTitle }}》`；简介 `collection.summary`；
- 元信息 `{{ collection.videoCount }} 条视频 · {{ formatDuration(collection.totalDurationSeconds) }} · 更新于 {{ dateText(collection.latestVideoTime) }}`；
- 状态小标签只显示非 0：草稿 `draftCount`、审核中 `reviewingCount`、已发布 `publishedCount`；
- 操作按钮「查看合集」。

- [ ] **Step 4: 合集详情页 `VideoCollection.vue`**

布局复制 `views/works/Detail.vue` 的 `.detail-top` / `.detail-grid` / `.detail-main` / `.hero-card` / `.catalog-card` / `.side-stack` 类名与纸墨样式，数据换为 `getVideoCollection(workId)`：

- 返回按钮「← 返回视频合集」→ `/works?module=videos`。
- Hero：封面、`《合集.workTitle》`、`短剧 ｜ {{ videoCount }} 条视频 ｜ {{ formatDuration(totalDurationSeconds) }} ｜ 最近更新 {{ dateText(latestVideoTime) }}`、`collection.summary`；主操作「＋ 生成视频」→ `/works/videos/create?workId=${workId}`。
- 「视频目录」表格列：视频名称（`title` + 编号）、来源分镜（`sourceChapterNo ? 第 ${no} 章 · ${sourceChapterTitle}` : `来源分镜未记录`）、预计时长、审核状态（`videoStateOf` 标签）、更新时间、操作（查看 / 删除草稿）。行点击或「查看」→ `/works/videos/${videoId}`。
- 右栏 `合集信息`：所属作品、章节数 `chapterCount`、分镜数 `storyboardCount`、视频数 `videoCount`、总时长；`视频状态`：草稿/审核中/已发布条数（由 `videos` 计算）；说明「每条视频单独提交审核与发布。」
- 空态：「这个作品还没有视频，选择一个分镜生成第一条。」
- 删除草稿调 `deleteVideo`，成功后重载并 `ElMessage.success`；错误走 `friendlyErrorMessage`。

- [ ] **Step 5: 生成流程 `VideoCreate.vue`**

- 步骤 2 由章节多选改为**分镜单选**：按 `chapterNo` 排序分组，每行显示 `第 N 章 · 章节标题`、正文摘要（`documentText` 截断）、分镜审核状态；`el-radio` 绑定 `selectedStoryboardId`。
- 已选作品无分镜时显示「这部作品还没有分镜，先去创作工作台生成分镜。」并禁用下一步。
- 底部提示「将在《{{ work.title }}》的合集中新增 1 条视频」。
- 步骤 3 默认标题：`selectedStoryboard.chapterTitle || '分镜视频'`，可编辑。
- 提交：`createVideo({ storyboardId: selectedStoryboardId, title, summary })`，成功跳 `/works/videos/${detail.video.videoId}`。
- 从 query `workId` 进入时自动选中该作品并跳到步骤 2。
- 删除 `toggleAll`、`chapterIds`、`storyboardCounts` 等不再使用的状态。

- [ ] **Step 6: 单条详情 `VideoDetail.vue`**

- 页签改 `storyboard / characters / assets`，标签「分镜内容 / 人物信息 / 资产」；删除集数页签、集号列、`episodes` 数据。
- 顶部信息用 `detail.video` + `detail.collection`：「所属合集《{{ collection.workTitle }}》」可点击回 `/works/${collection.workId}/videos`；不再出现「N 集」。
- 分镜内容页：`detail.storyboard` 存在时显示 `第 {{ chapterNo }} 章 · {{ chapterTitle }}`、字数、分镜正文（只读，保留现有富文本/纯文本渲染方式）；为 null 时显示「来源分镜未记录，这条视频是旧数据。」
- 人物信息：`characterAppearances(characters, detail.storyboard ? [detail.storyboard] : [])`。
- 右栏：编号、状态、预计时长、来源分镜、所属作品、创建/更新时间；版本记录、审核记录照旧。
- 操作按钮沿用现有状态机；同步失败直接展示后端消息。
- `utils/video.js` 删除 `selectedChapterStoryboards`。

- [ ] **Step 7: 清理 `VideoCard.vue`**

`grep -r "VideoCard" src` 无引用后删除文件。

- [ ] **Step 8: 构建与手动验证**

Run: `cd smart-script-web-user && npm run build`
Expected: 构建成功，无未使用变量报错。

启动 `npm run dev` 后走通：合集列表 → 合集详情 → 生成视频（单选一个分镜）→ 单条详情 → 提交审核。页面不得出现「集」「集数」「第几集」。

---

### Task 7: PC 审核端去掉集数

**Files:**
- Modify: `smart-script-web/src/views/copyright/ReviewWorkbench.vue`
- Modify: `smart-script-web/src/views/copyright/ReviewWorkContentPanel.vue`

**Interfaces:**
- Consumes: Task 5 的 `content.storyboard`（可能为 null）。

- [ ] **Step 1: 列表去掉集数列**

删除 `ReviewWorkbench.vue` 中：

```html
<el-table-column v-if="reviewTarget === 'video'" label="集数" width="90">
  ...{{ row.episodeCount }} 集
</el-table-column>
```

- [ ] **Step 2: 详情面板改为来源分镜**

`ReviewWorkContentPanel.vue`：
- 视频 meta 去掉 `{{ content.video?.episodeCount || 0 }} 集`，改为「预计时长 {{ formatDuration(content.video?.durationSeconds) }}」。
- 删除 `review-video-episodes` 分集表格及 `content.episodes` 引用。
- 新块「来源分镜」：`content.storyboard` 存在时显示 `第 {{ storyboard.chapterNo }} 章 · {{ storyboard.chapterTitle }}` 与正文；不存在时显示「来源分镜未记录（历史视频）」。
- 不再遍历 `content.storyboards` 展示整部作品的全部分镜。
- 删除只被分集表使用的样式与计算属性。

- [ ] **Step 3: 构建与手动验证**

Run: `cd smart-script-web && npm run build`
Expected: 构建成功。

启动后打开视频审核：列表无「集数」列；详情只有一条来源分镜；历史视频显示提示。

---

### Task 8: 全量回归与收尾

**Files:**
- 无新增文件。

- [ ] **Step 1: 后端全量测试**

Run: `"$MVN" -pl smartscript-content -am test -q`
Expected: 0 失败。

Run: `"$MVN" -pl smartscript-review -am test -q`
Expected: 0 失败。

Run: `"$MVN" test -q`
Expected: 全仓 0 失败。

- [ ] **Step 2: 前端全量测试与构建**

Run: `cd smart-script-web-user && npm test -- --run`
Expected: 0 失败（基线 128）。

Run: `cd smart-script-web-user && npm run build`
Expected: 成功。

Run: `cd smart-script-web && npm test -- --run`
Expected: 0 失败（基线 111 通过 / 1 跳过）。

Run: `cd smart-script-web && npm run build`
Expected: 成功。

- [ ] **Step 3: 端到端手动清单**

1. 未生成过视频的作品：合集列表不出现。
2. 选一个分镜生成：合集出现，视频数 +1，总时长增加该条时长。
3. 同一分镜再生成：视频数 +2，两条独立。
4. 提交其中一条审核：另一条仍可编辑/删除；合集状态标签计数正确。
5. PC 审核通过 → 创作者发布 → 下架 → 重新发布。
6. 删除来源分镜后同步该视频：提示「来源分镜已删除，无法同步」。
7. 历史视频（`source_storyboard_id` 为 NULL）：详情与审核显示「来源分镜未记录」，同步提示「历史视频没有来源分镜，不能同步」。
8. 用另一个账号访问合集详情：404，不返回作品信息。

- [ ] **Step 4: 汇报**

汇总改动文件、测试数量、手动验证结果与遗留项；不提交 commit。
