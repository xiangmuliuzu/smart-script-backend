package com.smartscript.platform.content.service;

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
 * 阿里云百炼「万相」视频生成客户端（异步任务）。
 *
 * 配置来自本机私有 .env.local：
 *   ALIYUN_VIDEO_BASE_URL 默认 https://dashscope.aliyuncs.com
 *   ALIYUN_VIDEO_API_KEY  百炼 API Key（缺失时调用直接报错，不发起请求）
 *   ALIYUN_VIDEO_MODEL    模型 ID，默认 wan2.2-t2v-plus（480P 单价最低）
 *   ALIYUN_VIDEO_SIZE     出片尺寸，默认 832*480；万相按具体宽高计费，默认 1920*1080 会贵好几倍
 *
 * 提交必须带 X-DashScope-Async: enable，返回 task_id；由定时任务轮询任务状态。
 * 失败一律抛 {@link AiServiceUnavailableException}，由控制器收敛为 503，绝不伪造视频地址。
 */
@Component
public class VideoGenerationClient
{
    private static final String SUBMIT_PATH = "/api/v1/services/aigc/video-generation/video-synthesis";

    private static final String TASK_PATH = "/api/v1/tasks/";

    private final String baseUrl;

    private final String apiKey;

    private final String model;

    private final String size;

    private final RestTemplate restTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    // 类里有两个构造函数（另一个给单测注入 RestTemplate），必须显式指定容器用哪个，
    // 否则 Spring 会退回寻找无参构造函数并报 No default constructor found。
    @Autowired
    public VideoGenerationClient(
            @Value("${ALIYUN_VIDEO_BASE_URL:https://dashscope.aliyuncs.com}") String baseUrl,
            @Value("${ALIYUN_VIDEO_API_KEY:}") String apiKey,
            @Value("${ALIYUN_VIDEO_MODEL:wan2.2-t2v-plus}") String model,
            @Value("${ALIYUN_VIDEO_SIZE:832*480}") String size)
    {
        this(baseUrl, apiKey, model, size, defaultRestTemplate());
    }

    /** 单测用：注入可 mock 的 RestTemplate。 */
    VideoGenerationClient(String baseUrl, String apiKey, String model, String size, RestTemplate restTemplate)
    {
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        this.size = size;
        this.restTemplate = restTemplate;
    }

    public boolean isConfigured()
    {
        return !apiKey.isEmpty();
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
        if (!isConfigured())
        {
            throw new AiServiceUnavailableException("视频生成服务未配置，请设置 ALIYUN_VIDEO_API_KEY");
        }
        String useModel = model == null || model.isBlank() ? this.model : model.trim();
        String useSize = targetSize == null || targetSize.isBlank() ? this.size : targetSize.trim();
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", useModel);
        ObjectNode input = body.putObject("input");
        input.put("prompt", prompt);
        ObjectNode parameters = body.putObject("parameters");
        parameters.put("size", useSize);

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
        try
        {
            ResponseEntity<String> response = restTemplate.exchange(
                    baseUrl + TASK_PATH + taskId, HttpMethod.GET, new HttpEntity<>(headers()), String.class);
            JsonNode node = objectMapper.readTree(response.getBody());
            JsonNode output = node.path("output");
            String status = mapStatus(output.path("task_status").asText(""));
            String videoUrl = output.path("video_url").asText("");
            String error = output.path("message").asText("");
            if (error.isEmpty())
            {
                error = output.path("code").asText("");
            }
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

    private static RestTemplate defaultRestTemplate()
    {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(60000);
        return new RestTemplate(factory);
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
