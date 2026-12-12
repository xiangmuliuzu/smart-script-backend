package com.smartscript.platform.content.service;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * 「每集验收 + 卷级快照」的提示词组装与结果解析。
 *
 * 与 AI 调用解耦，便于单测：
 *   - 验收固定 7 项（人物/因果/连续/道具/写法/伏笔/结构），≥5 项无 fail 才通过；
 *   - 快照只存当前值，长度上限 800 字（超长直接截断，不重试）。
 */
public final class ChapterReviewSupport
{
    /** 卷快照落库上限（字符） */
    public static final int SNAPSHOT_MAX = 800;

    /** 通过阈值：7 项中至少 5 项无 fail */
    public static final int PASS_MIN = 5;

    /** 七项检查项的顺序与中文名 */
    public static final String[][] ITEMS = {
            {"identity", "人物"},
            {"causality", "因果"},
            {"continuity", "连续性"},
            {"props", "道具"},
            {"style", "写法"},
            {"foreshadow", "伏笔"},
            {"structure", "结构"}
    };

    private ChapterReviewSupport()
    {
    }

    /** 验收用户提示：只带本集正文、上一集摘要、设定、台账与状态板。 */
    public static String reviewUserPrompt(String title, String prevSummary, String setting, String ledger, String body)
    {
        return reviewUserPrompt(title, prevSummary, setting, ledger, "", body);
    }

    /** 验收用户提示（带状态板）：状态板是「上一集结束时已经成立的状态」，是连续性的第一判据。 */
    public static String reviewUserPrompt(String title, String prevSummary, String setting, String ledger,
            String stateBoard, String body)
    {
        StringBuilder sb = new StringBuilder();
        sb.append("本集：").append(title == null ? "" : title).append("\n\n");
        if (prevSummary != null && !prevSummary.isBlank())
        {
            sb.append("【上一集摘要】\n").append(prevSummary.trim()).append("\n\n");
        }
        if (stateBoard != null && !stateBoard.isBlank())
        {
            sb.append("【状态板（进入本集前的既成事实：所在/持有/认知/约定）】\n").append(stateBoard.trim()).append("\n\n");
        }
        if (setting != null && !setting.isBlank())
        {
            sb.append("【设定（人物与关系口径）】\n").append(setting.trim()).append("\n\n");
        }
        if (ledger != null && !ledger.isBlank())
        {
            sb.append("【创作台账（已定事实）】\n").append(ledger.trim()).append("\n\n");
        }
        sb.append("【本集正文】\n").append(body == null ? "" : body.trim());
        return sb.toString();
    }

    /** 卷快照用户提示。 */
    public static String snapshotUserPrompt(String ledger, String summaries)
    {
        return "【创作台账】\n" + (ledger == null ? "（暂无）" : ledger)
                + "\n\n【本卷各集摘要】\n" + (summaries == null ? "（暂无）" : summaries)
                + "\n\n请输出卷级当前状态快照。";
    }

    /** 解析验收 JSON（容忍代码块包裹与说明文字）。 */
    public static JsonNode parse(String raw)
    {
        return ChapterSummarySupport.parseJson(raw);
    }

    /** 未通过项数（issues 里 level=fail 的条数，按项去重）。 */
    public static int failCount(JsonNode root)
    {
        if (root == null || root.isMissingNode()) return 0;
        java.util.Set<String> items = new java.util.HashSet<>();
        JsonNode issues = root.path("issues");
        if (issues.isArray())
        {
            for (JsonNode issue : issues)
            {
                if ("fail".equalsIgnoreCase(issue.path("level").asText("")) || "fail".equalsIgnoreCase(issue.path("result").asText("")))
                {
                    String item = issue.path("item").asText("").trim();
                    if (!item.isEmpty())
                    {
                        items.add(item);
                    }
                }
            }
        }
        return items.size();
    }

    /** 通过项数（7 - 未通过项数，下限 0）。 */
    public static int passScore(JsonNode root)
    {
        JsonNode score = root.path("score");
        if (score.isInt() || score.isNumber())
        {
            return Math.max(0, Math.min(ITEMS.length, score.asInt()));
        }
        return Math.max(0, ITEMS.length - failCount(root));
    }

    /** 是否通过：未通过项 ≤ (5 - PASS_MIN)，即至少 4 项 ok。 */
    public static boolean pass(JsonNode root)
    {
        return ITEMS.length - failCount(root) >= PASS_MIN;
    }

    /** 未通过明细，一行一项：中文名（key）：说明。 */
    public static String issuesText(JsonNode root)
    {
        StringBuilder sb = new StringBuilder();
        JsonNode issues = root.path("issues");
        if (!issues.isArray())
        {
            return "";
        }
        for (JsonNode issue : issues)
        {
            boolean fail = "fail".equalsIgnoreCase(issue.path("level").asText(""))
                    || "fail".equalsIgnoreCase(issue.path("result").asText(""));
            if (!fail)
            {
                continue;
            }
            String item = issue.path("item").asText("").trim();
            String detail = issue.path("detail").asText("").trim();
            String fix = issue.path("fix").asText("").trim();
            if (item.isEmpty() && detail.isEmpty())
            {
                continue;
            }
            if (sb.length() > 0)
            {
                sb.append('\n');
            }
            sb.append(labelOf(item)).append("：").append(detail.isEmpty() ? "未通过" : detail);
            if (!fix.isEmpty())
            {
                sb.append("（改法：").append(fix).append("）");
            }
        }
        return sb.toString();
    }

    /** 取卷快照正文（snapshot 字段），按上限截断。 */
    public static String snapshotOf(JsonNode root)
    {
        if (root == null || root.isMissingNode())
        {
            return "";
        }
        String text = root.path("snapshot").asText("").trim();
        if (text.isEmpty())
        {
            text = root.path("summary").asText("").trim();
        }
        return text.length() <= SNAPSHOT_MAX ? text : text.substring(0, SNAPSHOT_MAX);
    }

    private static String labelOf(String item)
    {
        for (String[] pair : ITEMS)
        {
            if (pair[0].equalsIgnoreCase(item))
            {
                return pair[1];
            }
        }
        return item;
    }
}
