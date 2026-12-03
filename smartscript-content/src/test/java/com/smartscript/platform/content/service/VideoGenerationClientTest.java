package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import com.smartscript.platform.content.exception.AiServiceUnavailableException;

/**
 * 阿里云百炼视频接口契约：提交必须带异步头，轮询要把官方状态收敛成任务轮询认识的口径，
 * 401/模型未开通要翻成人话。任何一条跑偏，作者侧看到的都是「生成失败」却没有原因。
 */
class VideoGenerationClientTest
{
    private static final String BASE = "https://dashscope.example.com";

    private static final String SUBMIT_URL = BASE + "/api/v1/services/aigc/video-generation/video-synthesis";

    private static final String TASK_URL = BASE + "/api/v1/tasks/t-1";

    private RestTemplate restTemplate;

    private MockRestServiceServer server;

    private VideoGenerationClient client;

    @BeforeEach
    void setUp()
    {
        restTemplate = new RestTemplate();
        server = MockRestServiceServer.bindTo(restTemplate).build();
        client = new VideoGenerationClient(BASE, "sk-test", "wan2.2-t2v-plus", "832*480", restTemplate);
    }

    @Test
    void submitPostsAsyncTaskAndReturnsTaskId()
    {
        server.expect(requestTo(SUBMIT_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("X-DashScope-Async", "enable"))
                .andExpect(jsonPath("$.model").value("wan2.2-t2v-plus"))
                .andExpect(jsonPath("$.input.prompt").value("雨夜便利店"))
                .andExpect(jsonPath("$.parameters.size").value("832*480"))
                .andRespond(withSuccess("{\"output\":{\"task_id\":\"t-1\"}}", MediaType.APPLICATION_JSON));

        assertEquals("t-1", client.submit("雨夜便利店"));
        server.verify();
    }

    @Test
    void submitUsesSelectedModelAndSize()
    {
        server.expect(requestTo(SUBMIT_URL))
                .andExpect(jsonPath("$.model").value("wanx2.1-t2v-plus"))
                .andExpect(jsonPath("$.parameters.size").value("1280*720"))
                .andRespond(withSuccess("{\"output\":{\"task_id\":\"t-2\"}}", MediaType.APPLICATION_JSON));
        // 模型/尺寸留空时回落到环境配置的默认值
        server.expect(requestTo(SUBMIT_URL))
                .andExpect(jsonPath("$.model").value("wan2.2-t2v-plus"))
                .andExpect(jsonPath("$.parameters.size").value("832*480"))
                .andRespond(withSuccess("{\"output\":{\"task_id\":\"t-3\"}}", MediaType.APPLICATION_JSON));

        assertEquals("t-2", client.submit("雨夜便利店", "wanx2.1-t2v-plus", "1280*720"));
        assertEquals("t-3", client.submit("雨夜便利店", null, " "));
        server.verify();
    }

    @Test
    void submitMapsAuthFailureToReadableMessage()
    {
        server.expect(requestTo(SUBMIT_URL))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"InvalidApiKey\",\"message\":\"Invalid API-key provided.\"}"));

        AiServiceUnavailableException error = assertThrows(AiServiceUnavailableException.class,
                () -> client.submit("雨夜便利店"));
        assertTrue(error.getMessage().contains("鉴权失败"), error.getMessage());
    }

    @Test
    void submitMapsUnopenedModelToReadableMessage()
    {
        server.expect(requestTo(SUBMIT_URL))
                .andRespond(withStatus(HttpStatus.NOT_FOUND)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"ModelNotFound\",\"message\":\"Model not found.\"}"));

        AiServiceUnavailableException error = assertThrows(AiServiceUnavailableException.class,
                () -> client.submit("雨夜便利店"));
        assertTrue(error.getMessage().contains("尚未开通"), error.getMessage());
        assertTrue(error.getMessage().contains("wan2.2-t2v-plus"), error.getMessage());
    }

    @Test
    void submitForwardsDurationOnlyWhenPositive()
    {
        server.expect(requestTo(SUBMIT_URL))
                .andExpect(jsonPath("$.parameters.duration").value(10))
                .andRespond(withSuccess("{\"output\":{\"task_id\":\"t-4\"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(SUBMIT_URL))
                .andExpect(jsonPath("$.parameters.duration").doesNotExist())
                .andRespond(withSuccess("{\"output\":{\"task_id\":\"t-5\"}}", MediaType.APPLICATION_JSON));

        assertEquals("t-4", client.submit("雨夜便利店", "wan2.6-t2v", "1280*720", 10));
        assertEquals("t-5", client.submit("雨夜便利店", "wan2.6-t2v", "1280*720", 0));
        server.verify();
    }

    @Test
    void submitMapsQuotaFailureToReadableMessage()
    {
        server.expect(requestTo(SUBMIT_URL))
                .andRespond(withStatus(HttpStatus.FORBIDDEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"AllocationQuota.FreeTierOnly\",\"message\":\"Free allocated quota exceeded.\"}"));

        AiServiceUnavailableException error = assertThrows(AiServiceUnavailableException.class,
                () -> client.submit("雨夜便利店"));
        assertTrue(error.getMessage().contains("额度已用完"), error.getMessage());
    }

    @Test
    void fetchMapsQuotaFailureReasonToReadableMessage()
    {
        server.expect(requestTo(TASK_URL))
                .andRespond(withSuccess(
                        "{\"output\":{\"task_status\":\"FAILED\",\"code\":\"Arrearage\","
                                + "\"message\":\"Access denied, please make sure your account is in good standing.\"}}",
                        MediaType.APPLICATION_JSON));

        VideoGenerationClient.TaskResult failed = client.fetch("t-1");
        assertEquals("failed", failed.getStatus());
        assertTrue(failed.getError().contains("额度已用完"), failed.getError());
    }

    @Test
    void fetchMapsProviderStatusesToJobStatuses()
    {
        // MockRestServiceServer 必须先排好响应序列，再发请求。
        server.expect(requestTo(TASK_URL))
                .andRespond(withSuccess("{\"output\":{\"task_status\":\"PENDING\"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TASK_URL))
                .andRespond(withSuccess("{\"output\":{\"task_status\":\"RUNNING\"}}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(TASK_URL))
                .andRespond(withSuccess(
                        "{\"output\":{\"task_status\":\"SUCCEEDED\",\"video_url\":\"https://cdn.example.com/v.mp4\"}}",
                        MediaType.APPLICATION_JSON));

        assertEquals("queued", client.fetch("t-1").getStatus());
        assertEquals("running", client.fetch("t-1").getStatus());
        VideoGenerationClient.TaskResult done = client.fetch("t-1");
        assertEquals("succeeded", done.getStatus());
        assertEquals("https://cdn.example.com/v.mp4", done.getVideoUrl());
        assertNull(done.getError());

        server.verify();
    }

    @Test
    void fetchSurfacesProviderFailureReason()
    {
        server.expect(requestTo(TASK_URL))
                .andRespond(withSuccess(
                        "{\"output\":{\"task_status\":\"FAILED\",\"code\":\"DataInspectionFailed\","
                                + "\"message\":\"Input data may contain inappropriate content.\"}}",
                        MediaType.APPLICATION_JSON));

        VideoGenerationClient.TaskResult failed = client.fetch("t-1");
        assertEquals("failed", failed.getStatus());
        assertTrue(failed.getError().contains("Input data may contain inappropriate content"),
                failed.getError());
    }

    @Test
    void unconfiguredClientReportsItself()
    {
        assertFalse(new VideoGenerationClient(BASE, "", "wan2.2-t2v-plus", "832*480", restTemplate).isConfigured());
        assertTrue(client.isConfigured());
        AiServiceUnavailableException error = assertThrows(AiServiceUnavailableException.class,
                () -> new VideoGenerationClient(BASE, "", "wan2.2-t2v-plus", "832*480", restTemplate)
                        .submit("雨夜便利店"));
        assertTrue(error.getMessage().contains("ALIYUN_VIDEO_API_KEY"), error.getMessage());
    }

    // ---------------------------------------------------------------- Agnes AI

    private static final String AGNES_BASE = "https://agnes.example.com";

    private static final String AGNES_SUBMIT_URL = AGNES_BASE + "/v1/videos";

    private VideoGenerationClient agnesClient()
    {
        return new VideoGenerationClient(BASE, "sk-test", "wan2.2-t2v-plus", "832*480",
                AGNES_BASE, "agnes-key", restTemplate);
    }

    @Test
    void agnesSubmitPostsTextTaskAndReturnsEncodedTaskId()
    {
        server.expect(requestTo(AGNES_SUBMIT_URL))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer agnes-key"))
                .andExpect(jsonPath("$.model").value("agnes-video-2.5-flash"))
                .andExpect(jsonPath("$.prompt").value("雨夜便利店"))
                .andExpect(jsonPath("$.mode").value("text"))
                .andExpect(jsonPath("$.aspect_ratio").value("16:9"))
                .andExpect(jsonPath("$.n").value(1))
                // Flash 只认 720P，超出 4-12 的时长要夹到 12
                .andExpect(jsonPath("$.size").value("720P"))
                .andExpect(jsonPath("$.seconds").value("12"))
                .andRespond(withSuccess("{\"id\":\"task_1\",\"video_id\":\"video_abc\",\"status\":\"queued\"}",
                        MediaType.APPLICATION_JSON));

        assertEquals("agnes:agnes-video-2.5-flash:video_abc",
                agnesClient().submit("雨夜便利店", "agnes-video-2.5-flash", "1080P", 30));
        server.verify();
    }

    @Test
    void agnesSubmitFallsBackToFiveSecondsAnd720P()
    {
        server.expect(requestTo(AGNES_SUBMIT_URL))
                .andExpect(jsonPath("$.size").value("720P"))
                .andExpect(jsonPath("$.seconds").value("5"))
                .andRespond(withSuccess("{\"task_id\":\"task_2\"}", MediaType.APPLICATION_JSON));

        // 没有 video_id 时退回 task_id，仍然能轮询
        assertEquals("agnes:agnes-video-2.5:task_2",
                agnesClient().submit("雨夜便利店", "agnes-video-2.5", null, null));
        server.verify();
    }

    @Test
    void agnesFetchPollsWithModelNameAndMapsCompleted()
    {
        server.expect(requestTo(AGNES_BASE + "/agnesapi?video_id=video_abc&model_name=agnes-video-2.5-flash"))
                .andRespond(withSuccess("{\"status\":\"queued\",\"progress\":0}", MediaType.APPLICATION_JSON));
        server.expect(requestTo(AGNES_BASE + "/agnesapi?video_id=video_abc&model_name=agnes-video-2.5-flash"))
                .andRespond(withSuccess("{\"status\":\"in_progress\",\"progress\":40}", MediaType.APPLICATION_JSON));
        // internal_status 还是 pending 也要以顶层 status 为准
        server.expect(requestTo(AGNES_BASE + "/agnesapi?video_id=video_abc&model_name=agnes-video-2.5-flash"))
                .andRespond(withSuccess("{\"status\":\"completed\",\"progress\":100,\"internal_status\":\"pending\","
                        + "\"url\":\"https://agnes.example.com/out/v.mp4\",\"error\":null}",
                        MediaType.APPLICATION_JSON));

        String taskId = "agnes:agnes-video-2.5-flash:video_abc";
        assertEquals("queued", agnesClient().fetch(taskId).getStatus());
        assertEquals("running", agnesClient().fetch(taskId).getStatus());
        VideoGenerationClient.TaskResult done = agnesClient().fetch(taskId);
        assertEquals("succeeded", done.getStatus());
        assertEquals("https://agnes.example.com/out/v.mp4", done.getVideoUrl());
        assertNull(done.getError());
        server.verify();
    }

    @Test
    void agnesFetchSurfacesFailureMessage()
    {
        server.expect(requestTo(AGNES_BASE + "/agnesapi?video_id=video_abc&model_name=agnes-video-2.5"))
                .andRespond(withSuccess("{\"status\":\"failed\",\"error\":{\"message\":\"Invalid reference media\"}}",
                        MediaType.APPLICATION_JSON));

        VideoGenerationClient.TaskResult failed = agnesClient().fetch("agnes:agnes-video-2.5:video_abc");
        assertEquals("failed", failed.getStatus());
        assertEquals("Invalid reference media", failed.getError());
        assertNull(failed.getVideoUrl());
        server.verify();
    }

    @Test
    void agnesSubmitMapsQueueFullToReadableMessage()
    {
        server.expect(requestTo(AGNES_SUBMIT_URL))
                .andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"code\":\"video_queue_full\",\"message\":\"video queue is full, please retry later\"}"));

        AiServiceUnavailableException error = assertThrows(AiServiceUnavailableException.class,
                () -> agnesClient().submit("雨夜便利店", "agnes-video-2.5-flash", "720P", 5));
        assertTrue(error.getMessage().contains("队列已满"), error.getMessage());
        server.verify();
    }

    @Test
    void agnesSubmitMapsAuthAndParameterErrors()
    {
        server.expect(requestTo(AGNES_SUBMIT_URL))
                .andRespond(withStatus(HttpStatus.UNAUTHORIZED)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"detail\":\"invalid api key\"}"));
        server.expect(requestTo(AGNES_SUBMIT_URL))
                .andRespond(withStatus(HttpStatus.BAD_REQUEST)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"detail\":\"seconds must be between 4 and 12\"}"));

        AiServiceUnavailableException auth = assertThrows(AiServiceUnavailableException.class,
                () -> agnesClient().submit("雨夜便利店", "agnes-video-2.5-flash", "720P", 5));
        assertTrue(auth.getMessage().contains("AGNES_VIDEO_API_KEY"), auth.getMessage());

        AiServiceUnavailableException badRequest = assertThrows(AiServiceUnavailableException.class,
                () -> agnesClient().submit("雨夜便利店", "agnes-video-2.5-flash", "720P", 5));
        assertTrue(badRequest.getMessage().contains("seconds must be between 4 and 12"),
                badRequest.getMessage());
        server.verify();
    }

    @Test
    void unconfiguredAgnesClientReportsItself()
    {
        VideoGenerationClient agnesOnly = new VideoGenerationClient(BASE, "", "wan2.2-t2v-plus", "832*480",
                AGNES_BASE, "agnes-key", restTemplate);
        assertTrue(agnesOnly.isConfigured());

        AiServiceUnavailableException error = assertThrows(AiServiceUnavailableException.class,
                () -> new VideoGenerationClient(BASE, "sk-test", "wan2.2-t2v-plus", "832*480",
                        AGNES_BASE, "", restTemplate)
                        .submit("雨夜便利店", "agnes-video-2.5-flash", "720P", 5));
        assertTrue(error.getMessage().contains("AGNES_VIDEO_API_KEY"), error.getMessage());
    }
}
