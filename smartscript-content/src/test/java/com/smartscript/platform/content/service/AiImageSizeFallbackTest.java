package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import com.ruoyi.framework.storage.ProfileStorageService;
import com.smartscript.platform.content.domain.AiChannel;
import com.smartscript.platform.content.dto.AppUploadResult;
import com.smartscript.platform.content.exception.AiServiceUnavailableException;
import com.smartscript.platform.content.service.impl.AiImageService;
import com.smartscript.platform.identity.IdentityProvider;

/**
 * 生图尺寸回落单元测试（E 模块）。
 *
 * 客户端为构图固定下发竖幅字面尺寸（1728x2304），但部分模型只认 2K/4K 档位。
 * 这里验证两件事：尺寸不被支持时服务端自己回落档位（第一次失败不扣积分），
 * 且按「渠道+模型」记住一次，后续不再每张先打一次必然失败的请求白等一轮。
 */
class AiImageSizeFallbackTest
{
    private static final String LITERAL = "1728x2304";

    private static final String CHARGE_SQL = "UPDATE sys_points_account SET balance = balance - ?, "
            + "total_spent = total_spent + ?, last_update_date = NOW() WHERE user_id = ? AND balance >= ?";

    private ImageGenerationClient client;

    private JdbcTemplate jdbcTemplate;

    private AiImageService service;

    @BeforeEach
    void setUp()
    {
        IAiChannelService channelService = mock(IAiChannelService.class);
        client = mock(ImageGenerationClient.class);
        AppContentFileUploadService uploads = mock(AppContentFileUploadService.class);
        IdentityProvider identityProvider = mock(IdentityProvider.class);
        jdbcTemplate = mock(JdbcTemplate.class);

        AiChannel channel = new AiChannel();
        channel.setChannelId(11L);
        channel.setChannelType(AiChannel.TYPE_IMAGE);
        channel.setBaseUrl("https://ark.test/api/v3");
        channel.setApiKey("test-key");
        channel.setDefaultModel("doubao-seedream-4-0-20260415");
        when(channelService.selectEnabledChannelList(AiChannel.TYPE_IMAGE)).thenReturn(List.of(channel));
        when(identityProvider.currentUserId()).thenReturn(9092L);
        when(jdbcTemplate.queryForObject(anyString(), eq(Integer.class), any())).thenReturn(500);
        when(jdbcTemplate.update(eq(CHARGE_SQL), any(), any(), any(), any())).thenReturn(1);
        AppUploadResult uploaded = new AppUploadResult();
        uploaded.setUrl("/profile/ai-image.png");
        when(uploads.upload(any(), eq("cover"))).thenReturn(uploaded);

        service = new AiImageService(channelService, client, uploads,
                mock(ProfileStorageService.class), identityProvider, jdbcTemplate);
    }

    private void reject(String size, String message)
    {
        when(client.generate(anyString(), anyString(), anyString(), anyString(), eq(size), anyString(), anyList()))
                .thenThrow(new AiServiceUnavailableException(message));
    }

    private void accept(String size, String arkUrl)
    {
        when(client.generate(anyString(), anyString(), anyString(), anyString(), eq(size), anyString(), anyList()))
                .thenReturn(arkUrl);
        when(client.download(arkUrl)).thenReturn(new byte[] {1, 2, 3});
    }

    private void generateOnce()
    {
        Map<String, Object> result = service.generate("故事封面正文", "", LITERAL, List.of(), null, null);
        assertEquals("/profile/ai-image.png", result.get("url"));
        assertEquals(50, result.get("pointsCost"));
    }

    @Test
    @DisplayName("字面尺寸被拒后回落 2K 出图，第二张不再试探字面尺寸")
    void fallsBackOnceAndRemembers()
    {
        reject(LITERAL, "生图服务返回错误：Invalid size");
        accept("2K", "https://ark.test/x.png");

        generateOnce();
        generateOnce();

        verify(client, times(1)).generate(anyString(), anyString(), anyString(), anyString(), eq(LITERAL),
                anyString(), anyList());
        verify(client, times(2)).generate(anyString(), anyString(), anyString(), anyString(), eq("2K"),
                anyString(), anyList());
        verify(jdbcTemplate, times(2)).update(eq(CHARGE_SQL), any(), any(), any(), any());
    }

    @Test
    @DisplayName("非尺寸类失败不回落、不扣积分")
    void otherFailureDoesNotRetry()
    {
        reject(LITERAL, "生图服务返回错误：内容政策不通过");

        assertThrows(AiServiceUnavailableException.class,
                () -> service.generate("故事封面正文", "", LITERAL, List.of(), null, null));

        verify(client, times(1)).generate(anyString(), anyString(), anyString(), anyString(), anyString(),
                anyString(), anyList());
        verify(jdbcTemplate, never()).update(anyString(), any(), any(), any(), any());
    }
}
