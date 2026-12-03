package com.smartscript.platform.content.service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;

/**
 * 视频生成客户端（异步任务），按模型标识路由到不同服务商：
 *   wan* / wanx*  → 阿里云百炼「万相」
 *   agnes-*       → Agnes AI（OpenAI Videos 兼容接口）
 *
 * 配置来自本机私有 .env.local：
 *   ALIYUN_VIDEO_BASE_URL  默认 https://dashscope.aliyuncs.com
 *   ALIYUN_VIDEO_API_KEY   百炼 API Key（缺失时调用直接报错，不发起请求）
 *   ALIYUN_VIDEO_MODEL     模型 ID，默认 wan2.2-t2v-plus（480P 单价最低）
 *   ALIYUN_VIDEO_SIZE      出片尺寸，默认 832*480；万相按具体宽高计费，默认 1920*1080 会贵好几倍
 *   AGNES_VIDEO_BASE_URL   默认 https://apihub.agnes-ai.com
 *   AGNES_VIDEO_API_KEY    Agnes API Key
 *
 * 百炼提交必须带 X-DashScope-Async: enable，返回 task_id；Agnes 提交 POST /v1/videos，
 * 返回 video_id，查询走 /agnesapi。任务 ID 以 agnes:<模型>:<video_id> 编码，
 * 轮询时据此路由，因此数据库里只存一个字符串即可。
 * 失败一律抛 {@link AiServiceUnavailableException}，由控制器收敛为 503，绝不伪造视频地址。
 */
@Component
public class VideoGenerationClient
{
    private static final String SUBMIT_PATH = "/api/v1/services/aigc/video-generation/video-synthesis";

    private static final String TASK_PATH = "/api/v1/tasks/";

    private static final String AGNES_SUBMIT_PATH = "/v1/videos";

    private static final String AGNES_QUERY_PATH = "/agnesapi";

    /** Agnes 任务 ID 前缀，用于轮询时区分服务商。 */
    static final String AGNES_PREFIX = "agnes:";

    private final String baseUrl;

    private final String apiKey;

    private final String model;

    private final String size;

    private final String agnesBaseUrl;

    private final String agnesApiKey;

    private final RestTemplate restTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    // 类里有两个构造函数（另一个给单测注入 RestTemplate），必须显式指定容器用哪个，
    // 否则 Spring 会退回寻找无参构造函数并报 No default constructor found。
    @Autowired
    public VideoGenerationClient(
            @Value("${ALIYUN_VIDEO_BASE_URL:https://dashscope.aliyuncs.com}") String baseUrl,
            @Value("${ALIYUN_VIDEO_API_KEY:}") String apiKey,
            @Value("${ALIYUN_VIDEO_MODEL:wan2.2-t2v-plus}") String model,
            @Value("${ALIYUN_VIDEO_SIZE:832*480}") String size,
            @Value("${AGNES_VIDEO_BASE_URL:https://apihub.agnes-ai.com}") String agnesBaseUrl,
            @Value("${AGNES_VIDEO_API_KEY:}") String agnesApiKey)
    {
        this(baseUrl, apiKey, model, size, agnesBaseUrl, agnesApiKey, defaultRestTemplate());
    }

    /** 单测用：注入可 mock 的 RestTemplate，Agnes 配置留空。 */
    VideoGenerationClient(String baseUrl, String apiKey, String model, String size, RestTemplate restTemplate)
    {
        this(baseUrl, apiKey, model, size, "https://apihub.agnes-ai.com", "", restTemplate);
    }

    /** 单测用：注入可 mock 的 RestTemplate。 */
    VideoGenerationClient(String baseUrl, String apiKey, String model, String size, String agnesBaseUrl,
            String agnesApiKey, RestTemplate restTemplate)
    {
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.size = size;
        this.agnesBaseUrl = normalizeAgnesBase(agnesBaseUrl);
        this.agnesApiKey = agnesApiKey == null ? "" : agnesApiKey.trim();
        this.restTemplate = restTemplate;
    }

    /** 任一服务商配置了 Key 就能派发任务；轮询任务据此决定是否继续跑。 */
    public boolean isConfigured()
    {
        return !apiKey.isEmpty() || !agnesApiKey.isEmpty();
    }

    /** 提交生成任务，返回百炼任务 ID（使用环境配置的模型与尺寸）。 */
    public String submit(String prompt)
    {
        return submit(prompt, model, size);
    }

    /**
     * 提交生成任务，返回百炼任务 ID。
     *
     * @param model 模型标识；空则用环境配置的默认模型
     * @param targetSize 出片尺寸（width*height）；空则用环境配置的默认尺寸
     */
    public String submit(String prompt, String model, String targetSize)
    {
        return submit(prompt, model, targetSize, null);
    }

    /**
     * 提交生成任务，返回百炼任务 ID。
     *
     * @param model 模型标识；空则用环境配置的默认模型
     * @param targetSize 出片尺寸（width*height）；空则用环境配置的默认尺寸
     * @param durationSeconds 出片时长（秒）；空或 0 不传，由上游模型决定
     */
    public String submit(String prompt, String model, String targetSize, Integer durationSeconds)
    {
        String useModel = model == null || model.isBlank() ? this.model : model.trim();
        if (isAgnesModel(useModel))
        {
            return submitAgnes(prompt, useModel, targetSize, durationSeconds);
        }
        if (apiKey.isEmpty())
        {
            throw new AiServiceUnavailableException("视频生成服务未配置，请设置 ALIYUN_VIDEO_API_KEY");
        }
        String useSize = targetSize == null || targetSize.isBlank() ? this.size : targetSize.trim();
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", useModel);
        ObjectNode input = body.putObject("input");
        input.put("prompt", prompt);
        ObjectNode parameters = body.putObject("parameters");
        parameters.put("size", useSize);
        if (durationSeconds != null && durationSeconds > 0)
        {
            parameters.put("duration", durationSeconds);
        }

        try
        {
            ResponseEntity<String> response = restTemplate.postForEntity(
                    baseUrl + SUBMIT_PATH, new HttpEntity<>(body.toString(), headers()), String.class);
            JsonNode node = objectMapper.readTree(response.getBody());
            String taskId = node.path("output").path("task_id").asText("");
            if (taskId.isEmpty())
            {
                throw new AiServiceUnavailableException("视频生成服务未返回任务ID");
            }
            return taskId;
        }
        catch (HttpStatusCodeException e)
        {
            throw new AiServiceUnavailableException(describe(e, useModel));
        }
        catch (AiServiceUnavailableException e)
        {
            throw e;
        }
        catch (Exception e)
        {
            throw new AiServiceUnavailableException("视频生成服务连接失败：" + e.getMessage());
        }
    }

    /** 查询任务；返回状态、成片地址与失败原因。 */
    public TaskResult fetch(String taskId)
    {
        if (taskId != null && taskId.startsWith(AGNES_PREFIX))
        {
            return fetchAgnes(taskId);
        }
        try
        {
            ResponseEntity<String> response = restTemplate.exchange(
                    baseUrl + TASK_PATH + taskId, HttpMethod.GET, new HttpEntity<>(headers()), String.class);
            JsonNode node = objectMapper.readTree(response.getBody());
            JsonNode output = node.path("output");
            String status = mapStatus(output.path("task_status").asText(""));
            String videoUrl = output.path("video_url").asText("");
            String error = readableTaskError(output.path("message").asText(""),
                    output.path("code").asText(""));
            return new TaskResult(status, videoUrl.isEmpty() ? null : videoUrl,
                    error.isEmpty() ? null : error);
        }
        catch (HttpStatusCodeException e)
        {
            throw new AiServiceUnavailableException(describe(e));
        }
        catch (Exception e)
        {
            throw new AiServiceUnavailableException("视频生成服务连接失败：" + e.getMessage());
        }
    }

    /**
     * 上游的欠费/额度耗尽常把原因放在 code（Arrearage、AllocationQuota.*），
     * message 只说 "Access denied"，两个字段都要看。
     */
    private static String readableTaskError(String message, String code)
    {
        String raw = message.isEmpty() ? code : message;
        String lower = (message + " " + code).toLowerCase(Locale.ROOT);
        if (lower.contains("quota") || lower.contains("arrearage") || raw.contains("额度")
                || raw.contains("欠费") || raw.contains("余额不足"))
        {
            return "视频生成额度已用完或账号余额不足，请到阿里云百炼控制台充值/调整额度后重试";
        }
        return raw;
    }

    /** 百炼任务状态收敛为轮询任务认识的 queued/running/succeeded/failed/cancelled。 */
    private static String mapStatus(String raw)
    {
        switch (raw.toUpperCase(Locale.ROOT))
        {
            case "PENDING":
                return "queued";
            case "RUNNING":
                return "running";
            case "SUCCEEDED":
                return "succeeded";
            case "FAILED":
                return "failed";
            case "CANCELED":
            case "CANCELLED":
                return "cancelled";
            default:
                return raw.toLowerCase(Locale.ROOT);
        }
    }

    private HttpHeaders headers()
    {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey);
        headers.set("X-DashScope-Async", "enable");
        return headers;
    }

    private String describe(HttpStatusCodeException e)
    {
        return describe(e, model);
    }

    private String describe(HttpStatusCodeException e, String modelName)
    {
        try
        {
            JsonNode node = objectMapper.readTree(e.getResponseBodyAsString());
            String code = node.path("code").asText("");
            String message = node.path("message").asText("");
            if (e.getStatusCode().value() == 401 || "InvalidApiKey".equalsIgnoreCase(code))
            {
                return "视频生成服务鉴权失败，请检查 ALIYUN_VIDEO_API_KEY";
            }
            String lowerCode = code.toLowerCase(Locale.ROOT);
            if (lowerCode.contains("quota") || lowerCode.contains("arrearage")
                    || lowerCode.contains("insufficient") || message.contains("额度")
                    || message.contains("欠费"))
            {
                return "视频生成额度已用完或账号余额不足，请到阿里云百炼控制台充值/调整额度后重试";
            }
            if (lowerCode.contains("model") && (lowerCode.contains("notfound")
                    || lowerCode.contains("notexist") || lowerCode.contains("notopen")
                    || lowerCode.contains("accessdenied")))
            {
                return "阿里云账号尚未开通视频模型 " + modelName + "，请先在百炼控制台开通后再试";
            }
            if (!message.isEmpty())
            {
                return "视频生成服务返回错误：" + message;
            }
        }
        catch (Exception ignored)
        {
            // 响应不是 JSON 时回落到状态码。
        }
        return "视频生成服务返回错误（HTTP " + e.getStatusCode().value() + "）";
    }

    /** Agnes 模型标识一律以 agnes- 前缀区分服务商。 */
    private static boolean isAgnesModel(String model)
    {
        return model != null && model.toLowerCase(Locale.ROOT).startsWith("agnes-");
    }

    /**
     * Agnes 只接受 720P/1080P/1K/2K 档位，Flash 更是只认 720P；
     * 库里存的宽高（如 832*480）一律归一到 720P。
     */
    private static String agnesSize(String model, String targetSize)
    {
        if (model.toLowerCase(Locale.ROOT).endsWith("-flash"))
        {
            return "720P";
        }
        if (targetSize != null)
        {
            String text = targetSize.trim().toUpperCase(Locale.ROOT);
            if ("720P".equals(text) || "1080P".equals(text) || "1K".equals(text) || "2K".equals(text))
            {
                return text;
            }
        }
        return "720P";
    }

    /** Agnes 时长只认 4–12 秒的字符串，缺省 5。 */
    private static String agnesSeconds(Integer durationSeconds)
    {
        int seconds = durationSeconds == null || durationSeconds <= 0 ? 5 : durationSeconds;
        seconds = Math.max(4, Math.min(12, seconds));
        return String.valueOf(seconds);
    }

    private String submitAgnes(String prompt, String useModel, String targetSize, Integer durationSeconds)
    {
        if (agnesApiKey.isEmpty())
        {
            throw new AiServiceUnavailableException("视频生成服务未配置，请设置 AGNES_VIDEO_API_KEY");
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", useModel);
        body.put("prompt", prompt);
        body.put("seconds", agnesSeconds(durationSeconds));
        body.put("mode", "text");
        body.put("size", agnesSize(useModel, targetSize));
        body.put("aspect_ratio", "16:9");
        body.put("n", 1);

        try
        {
            ResponseEntity<String> response = restTemplate.postForEntity(
                    agnesBaseUrl + AGNES_SUBMIT_PATH,
                    new HttpEntity<>(body.toString(), agnesHeaders()), String.class);
            JsonNode node = objectMapper.readTree(response.getBody());
            String videoId = firstNonEmpty(node.path("video_id").asText(""), node.path("id").asText(""),
                    node.path("task_id").asText(""));
            if (videoId.isEmpty())
            {
                throw new AiServiceUnavailableException("视频生成服务未返回任务ID");
            }
            return AGNES_PREFIX + useModel + ":" + videoId;
        }
        catch (HttpStatusCodeException e)
        {
            throw new AiServiceUnavailableException(describeAgnes(e));
        }
        catch (AiServiceUnavailableException e)
        {
            throw e;
        }
        catch (Exception e)
        {
            throw new AiServiceUnavailableException("视频生成服务连接失败：" + e.getMessage());
        }
    }

    private TaskResult fetchAgnes(String taskId)
    {
        String payload = taskId.substring(AGNES_PREFIX.length());
        int sep = payload.indexOf(':');
        String modelName = sep < 0 ? "" : payload.substring(0, sep);
        String videoId = sep < 0 ? payload : payload.substring(sep + 1);
        try
        {
            String url = agnesBaseUrl + AGNES_QUERY_PATH + "?video_id=" + encode(videoId)
                    + (modelName.isEmpty() ? "" : "&model_name=" + encode(modelName));
            ResponseEntity<String> response = restTemplate.exchange(
                    url, HttpMethod.GET, new HttpEntity<>(agnesHeaders()), String.class);
            JsonNode node = objectMapper.readTree(response.getBody());
            String status = mapAgnesStatus(node.path("status").asText(""));
            String videoUrl = "succeeded".equals(status) ? node.path("url").asText("") : "";
            String error = "failed".equals(status)
                    ? firstNonEmpty(node.path("error").path("message").asText(""), "视频生成失败")
                    : "";
            return new TaskResult(status, videoUrl.isEmpty() ? null : videoUrl,
                    error.isEmpty() ? null : error);
        }
        catch (HttpStatusCodeException e)
        {
            throw new AiServiceUnavailableException(describeAgnes(e));
        }
        catch (Exception e)
        {
            throw new AiServiceUnavailableException("视频生成服务连接失败：" + e.getMessage());
        }
    }

    private static String mapAgnesStatus(String raw)
    {
        switch (raw.toLowerCase(Locale.ROOT))
        {
            case "queued":
            case "pending":
                return "queued";
            case "in_progress":
            case "running":
                return "running";
            case "completed":
            case "succeeded":
                return "succeeded";
            case "failed":
                return "failed";
            case "cancelled":
            case "canceled":
                return "cancelled";
            default:
                return raw.toLowerCase(Locale.ROOT);
        }
    }

    private HttpHeaders agnesHeaders()
    {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(agnesApiKey);
        return headers;
    }

    /** Agnes 的 401/403、队列满、额度不足和参数错误各有各的说法，逐类翻译。 */
    private String describeAgnes(HttpStatusCodeException e)
    {
        int statusCode = e.getStatusCode().value();
        if (statusCode == 401 || statusCode == 403)
        {
            return "视频生成服务鉴权失败，请检查 AGNES_VIDEO_API_KEY";
        }
        JsonNode node = null;
        try
        {
            node = objectMapper.readTree(e.getResponseBodyAsString());
        }
        catch (Exception ignored)
        {
            // 非 JSON 响应，回落到状态码。
        }
        String code = node == null ? "" : firstNonEmpty(node.path("code").asText(""),
                node.path("error").path("code").asText(""));
        String message = node == null ? "" : firstNonEmpty(node.path("message").asText(""),
                node.path("detail").asText(""), node.path("error").path("message").asText(""));
        String lower = (code + " " + message).toLowerCase(Locale.ROOT);
        if (lower.contains("queue_full") || lower.contains("queue is full") || lower.contains("队列"))
        {
            return "Agnes 视频生成队列已满，请稍后重试";
        }
        if (lower.contains("quota") || lower.contains("balance") || lower.contains("insufficient")
                || message.contains("额度") || message.contains("余额"))
        {
            return "视频生成额度已用完或账号余额不足，请到 Agnes 平台充值后重试";
        }
        if (!message.isEmpty())
        {
            return "视频生成服务返回错误：" + message;
        }
        return "视频生成服务返回错误（HTTP " + statusCode + "）";
    }

    private static String firstNonEmpty(String... values)
    {
        for (String value : values)
        {
            if (value != null && !value.isEmpty())
            {
                return value;
            }
        }
        return "";
    }

    private static String encode(String value)
    {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static RestTemplate defaultRestTemplate()
    {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(60000);
        return new RestTemplate(factory);
    }

    /**
     * 文档给的 Base URL 是 https://apihub.agnes-ai.com/v1，而查询接口在站点根 /agnesapi，
     * 所以这里统一收敛到站点根，避免拼出 /v1/v1/videos 或 /v1/agnesapi。
     */
    private static String normalizeAgnesBase(String value)
    {
        String text = trimTrailingSlash(value);
        if (text.toLowerCase(Locale.ROOT).endsWith("/v1"))
        {
            text = trimTrailingSlash(text.substring(0, text.length() - 3));
        }
        return text;
    }

    private static String trimTrailingSlash(String value)
    {
        String text = value == null ? "" : value.trim();
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }

    /** 一次任务查询的结果。status 取值 queued/running/succeeded/failed/cancelled。 */
    public static final class TaskResult
    {
        private final String status;

        private final String videoUrl;

        private final String error;

        public TaskResult(String status, String videoUrl, String error)
        {
            this.status = status;
            this.videoUrl = videoUrl;
            this.error = error;
        }

        public String getStatus()
        {
            return status;
        }

        public String getVideoUrl()
        {
            return videoUrl;
        }

        public String getError()
        {
            return error;
        }
    }
}
