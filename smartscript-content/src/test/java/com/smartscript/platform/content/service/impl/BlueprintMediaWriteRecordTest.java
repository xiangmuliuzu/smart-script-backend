package com.smartscript.platform.content.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.dto.AppAiWriteRecordInsert;
import com.smartscript.platform.content.mapper.AppAiWriteRecordMapper;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.service.IAppWorkLedgerService;
import com.smartscript.platform.identity.IdentityProvider;

/**
 * 无 AI 起稿会话的作品写回图片资料时，新建的 sys_ai_write_record 必须补齐
 * pov / language_style / pace 三列（库上是 NOT NULL 且无默认值），否则保存直接 500。
 */
class BlueprintMediaWriteRecordTest
{
    private static final Long USER_ID = 106L;
    private static final Long WORK_ID = 165L;

    private AppAiWriteRecordMapper records;
    private BlueprintService service;

    @BeforeEach
    void setUp() throws Exception
    {
        records = mock(AppAiWriteRecordMapper.class);
        SysContentWorkMapper workMapper = mock(SysContentWorkMapper.class);
        SysWork work = new SysWork();
        work.setAuthorId(USER_ID);
        work.setTitle("测试作品");
        when(workMapper.selectWorkById(WORK_ID)).thenReturn(work);

        IdentityProvider identity = mock(IdentityProvider.class);
        when(identity.currentUserId()).thenReturn(USER_ID);

        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());

        service = new BlueprintService(mock(AiWriteServiceImpl.class), records,
                null, mock(IAppWorkLedgerService.class), identity, transactions);
        setField(service, "workMapper", workMapper);

        when(records.selectBlueprintByWork(eq(USER_ID), eq(WORK_ID))).thenReturn(null);
        when(records.insertWriteRecord(any())).thenAnswer(inv ->
        {
            AppAiWriteRecordInsert row = inv.getArgument(0);
            row.setRecordId(9001L);
            return 1;
        });
    }

    @Test
    @DisplayName("图库选图保存：新建记录带齐三列非空值，不再触发 NOT NULL 约束")
    void mediaRecordCarriesNotNullColumns()
    {
        service.saveMediaForWork(WORK_ID, Map.of("characters", Map.of("阿澜", Map.of(
                "portraitUrl", "http://x/portrait.png",
                "threeViewUrls", Map.of(
                        "front", "http://x/front.png",
                        "side", "http://x/side.png",
                        "back", "http://x/back.png")))));

        ArgumentCaptor<AppAiWriteRecordInsert> captor =
                ArgumentCaptor.forClass(AppAiWriteRecordInsert.class);
        verify(records).insertWriteRecord(captor.capture());
        AppAiWriteRecordInsert row = captor.getValue();

        assertEquals("", row.getPov());
        assertEquals("", row.getLanguageStyle());
        assertEquals("", row.getPace());
        assertEquals(USER_ID, row.getUserId());
        assertEquals(WORK_ID, row.getWorkId());
        assertNotNull(row.getOutputContent());
    }

    private static void setField(Object target, String name, Object value) throws Exception
    {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
