package com.smartscript.platform.content.service;

import java.util.List;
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
 * 火山方舟 Seedream 生图客户端（E 模块）。
 *
 * 与 {@link VideoGenerationClient} 不同，配置不来自环境变量而是 sys_ai_channel 里
 * channel_type=image 的启用渠道（管理端维护 baseUrl/apiKey/models），渠道解析与
 * 结果转存在 {@link AiImageService} 完成，本类只负责一次同步的 images/generations 调用。
 *
 * 生图是同步接口（几十秒级，排队可到分钟级），读超时放宽到 300s。
 * 失败一律抛 {@link AiServiceUnavailableException}，由控制器收敛为 503，绝不伪造图片地址。
 */
@Component
public class ImageGenerationClient
{
    private static final String GENERATE_PATH = "/images/generations";

    private final ObjectMapper objectMapper = new ObjectMapper();

    private final RestTemplate restTemplate;

    public ImageGenerationClient()
    {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10000);
        // 读超时必须长于方舟排队出图的最慢一档：这里先断，客户端再等也没用，
        // 而图已经在方舟侧生成计费，等于白烧一张额度。客户端超时保留更长的余量。
        factory.setReadTimeout(300000);
        this.restTemplate = new RestTemplate(factory);
    }

    /**
     * 调一次生图，返回方舟结果图地址（有时效，调用方应尽快转存）。
     *
     * @param baseUrl        渠道基址，如 https://ark.cn-beijing.volces.com/api/v3
     * @param apiKey         渠道密钥
     * @param model          模型 ID，如 doubao-seedream-4-0-20260415
     * @param prompt         正向提示词（已渲染）
     * @param size           尺寸（如 2K / 1728x2304），空则不下发由服务端自适应
     * @param negativePrompt 负向提示词，可空
     * @param refs           参考图（http(s) 或 data:image base64），可空
     */
    public String generate(String baseUrl, String apiKey, String model, String prompt,
            String size, String negativePrompt, List<String> refs)
    {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("model", model);
        body.put("prompt", prompt);
        if (size != null && !size.isBlank())
        {
            body.put("size", size.trim());
        }
        body.put("watermark", false);
        if (negativePrompt != null && !negativePrompt.isBlank())
        {
            body.put("negative_prompt", negativePrompt.trim());
        }
        if (refs != null && !refs.isEmpty())
        {
            ArrayNode image = body.putArray("image");
            for (String ref : refs)
            {
                image.add(ref);
            }
        }
        try
        {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            headers.setBearerAuth(apiKey);
            ResponseEntity<String> response = restTemplate.postForEntity(
                    trimTrailingSlash(baseUrl) + GENERATE_PATH, new HttpEntity<>(body.toString(), headers), String.class);
            JsonNode node = objectMapper.readTree(response.getBody());
            String url = node.path("data").path(0).path("url").asText("");
            if (url.isEmpty())
            {
                throw new AiServiceUnavailableException("生图服务未返回图片地址");
            }
            return url;
        }
        catch (HttpStatusCodeException e)
        {
            throw new AiServiceUnavailableException(describe(e, model));
        }
        catch (AiServiceUnavailableException e)
        {
            throw e;
        }
        catch (Exception e)
        {
            throw new AiServiceUnavailableException("生图服务连接失败：" + e.getMessage());
        }
    }

    /** 下载方舟结果图（地址仅 24h 有效，必须转存后再下发）。 */
    public byte[] download(String arkUrl)
    {
        try
        {
            // 必须走 URI：TOS 预签名 URL 自带 %XX 编码的签名参数，
            // 用字符串重载会被 RestTemplate 当 URI 模板二次编码，签名失真报 AuthorizationHeaderMalformed。
            ResponseEntity<byte[]> response = restTemplate.getForEntity(java.net.URI.create(arkUrl), byte[].class);
            byte[] bytes = response.getBody();
            if (bytes == null || bytes.length == 0)
            {
                throw new AiServiceUnavailableException("生图结果下载失败：响应为空");
            }
            return bytes;
        }
        catch (AiServiceUnavailableException e)
        {
            throw e;
        }
        catch (Exception e)
        {
            throw new AiServiceUnavailableException("生图结果下载失败：" + e.getMessage());
        }
    }

    /** 从响应体里提取可展示的错误信息；不透出密钥等敏感内容。 */
    private String describe(HttpStatusCodeException e, String model)
    {
        try
        {
            JsonNode node = objectMapper.readTree(e.getResponseBodyAsString());
            JsonNode error = node.path("error");
            String code = error.path("code").asText("");
            String message = error.path("message").asText("");
            if ("ModelNotOpen".equals(code))
            {
                return "方舟账号尚未开通生图模型 " + model + "，请先在火山方舟控制台开通后再试";
            }
            if (!message.isEmpty())
            {
                return "生图服务返回错误：" + message;
            }
        }
        catch (Exception ignored)
        {
            // 响应不是 JSON 时回落到状态码。
        }
        return "生图服务返回错误（HTTP " + e.getStatusCode().value() + "）";
    }

    private static String trimTrailingSlash(String value)
    {
        String text = value == null ? "" : value.trim();
        return text.endsWith("/") ? text.substring(0, text.length() - 1) : text;
    }
}
