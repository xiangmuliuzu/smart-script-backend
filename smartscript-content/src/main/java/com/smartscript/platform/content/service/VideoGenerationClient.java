package com.smartscript.platform.content.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpStatusCodeException;
import org.springframework.web.client.RestTemplate;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;

/**
 * 火山方舟 Seedance 视频生成客户端。
 *
 * 配置来自本机私有 .env.local：
 *   ARK_VIDEO_BASE_URL 默认 https://ark.cn-beijing.volces.com/api/v3
 *   ARK_VIDEO_API_KEY  方舟 API Key（缺失时调用直接报错，不发起请求）
 *   ARK_VIDEO_MODEL    模型 ID，如 doubao-seedance-2-0-fast-260128
 *
 * 生成是异步任务：submit 返回任务 ID，由定时任务轮询 fetch。
 * 失败一律抛 {@link AiServiceUnavailableException}，由控制器收敛为 503，绝不伪造视频地址。
 */
@Component
public class VideoGenerationClient
{
    private static final String SUBMIT_PATH = "/contents/generations/tasks";

    private final String baseUrl;

    private final String apiKey;

    private final String model;

    private final RestTemplate restTemplate;

    private final ObjectMapper objectMapper = new ObjectMapper();

    public VideoGenerationClient(
            @Value("${ARK_VIDEO_BASE_URL:https://ark.cn-beijing.volces.com/api/v3}") String baseUrl,
            @Value("${ARK_VIDEO_API_KEY:}") String apiKey,
            @Value("${ARK_VIDEO_MODEL:doubao-seedance-2-0-fast-260128}") String model)
    {
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.model = model;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        factory.setReadTimeout(60000);
        this.restTemplate = new RestTemplate(factory);
    }

    public boolean isConfigured()
    {
        return !apiKey.isEmpty();
    }

    /** 提交生成任务，返回方舟任务 ID。 */
    public String submit(String prompt)
    {
        if (!isConfigured())
        {
            throw new AiServiceUnavailableException("视频生成服务未配置，请设置 ARK_VIDEO_API_KEY");
        }
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        ArrayNode content = body.putArray("content");
        ObjectNode text = content.addObject();
        text.put("type", "text");
        text.put("text", prompt);

        try
        {
            ResponseEntity<String> response = restTemplate.postForEntity(
                    baseUrl + SUBMIT_PATH, new HttpEntity<>(body.toString(), headers()), String.class);
            JsonNode node = objectMapper.readTree(response.getBody());
            String taskId = node.path("id").asText("");
            if (taskId.isEmpty())
            {
                throw new AiServiceUnavailableException("视频生成服务未返回任务ID");
            }
            return taskId;
        }
        catch (HttpStatusCodeException e)
        {
            throw new AiServiceUnavailableException(describe(e));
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
                    baseUrl + SUBMIT_PATH + "/" + taskId, org.springframework.http.HttpMethod.GET,
                    new HttpEntity<>(headers()), String.class);
            JsonNode node = objectMapper.readTree(response.getBody());
            String status = node.path("status").asText("");
            String videoUrl = node.path("content").path("video_url").asText("");
            String error = node.path("error").path("message").asText("");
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

    private HttpHeaders headers()
    {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(apiKey);
        return headers;
    }

    private String describe(HttpStatusCodeException e)
    {
        try
        {
            JsonNode node = objectMapper.readTree(e.getResponseBodyAsString());
            JsonNode error = node.path("error");
            String code = error.path("code").asText("");
            String message = error.path("message").asText("");
            if ("ModelNotOpen".equals(code))
            {
                return "方舟账号尚未开通视频模型 " + model + "，请先在火山方舟控制台开通后再试";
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
