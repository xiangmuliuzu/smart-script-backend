package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import java.math.BigDecimal;
import java.util.Date;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.smartscript.platform.content.domain.SysPromotionApplication;
import com.smartscript.platform.content.domain.SysPromotionSlot;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.dto.PromotionApplyRequest;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.content.mapper.SysPromotionApplicationMapper;
import com.smartscript.platform.content.mapper.SysPromotionSlotMapper;
import com.smartscript.platform.content.service.impl.PromotionServiceImpl;

/**
 * 同一作品同期重复申请：App 推广向导写「同一作品同一时段只能占一个坑位」，
 * 提交时必须按 work_id + 时间窗拦下来，而不是只按位次拦。
 */
class PromotionWorkPeriodConflictTest
{
    private SysPromotionSlotMapper slotMapper;

    private SysPromotionApplicationMapper applicationMapper;

    private SysContentWorkMapper workMapper;

    private PromotionServiceImpl service;

    @BeforeEach
    void setUp()
    {
        slotMapper = mock(SysPromotionSlotMapper.class);
        applicationMapper = mock(SysPromotionApplicationMapper.class);
        workMapper = mock(SysContentWorkMapper.class);
        service = new PromotionServiceImpl();
        ReflectionTestUtils.setField(service, "slotMapper", slotMapper);
        ReflectionTestUtils.setField(service, "applicationMapper", applicationMapper);
        ReflectionTestUtils.setField(service, "workMapper", workMapper);

        SysWork work = new SysWork();
        work.setWorkId(212L);
        work.setStatus("on_shelf");
        when(workMapper.selectOwnedWork(212L, 9102L)).thenReturn(work);

        SysPromotionSlot slot = new SysPromotionSlot();
        slot.setSlotType("hot");
        slot.setSlotNo(3);
        slot.setPricePerDay(new BigDecimal("70.00"));
        slot.setEnabled("1");
        when(slotMapper.selectSlotByNo("hot", 3)).thenReturn(slot);

        // 位次本身不冲突，只有作品同期冲突
        when(applicationMapper.countConflicts(any(), any(), any(), any(), any(), any(), any())).thenReturn(0);
    }

    private PromotionApplyRequest request()
    {
        PromotionApplyRequest request = new PromotionApplyRequest();
        request.setWorkId(212L);
        request.setSlotType("hot");
        request.setSlotNo(3);
        request.setDays(7);
        request.setStartTime(new Date(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(1)));
        return request;
    }

    @Test
    @DisplayName("同作品同期重复申请被拒：位次不同也拦，且不落库")
    void rejectsOverlappingApplicationForSameWork()
    {
        when(applicationMapper.countWorkPeriodConflicts(eq(212L), any(), any(), any(), any())).thenReturn(1);

        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> service.apply(request(), 9102L));

        assertEquals("同一作品在所选时段已有推广申请，请先取消原申请或调整投放时段", error.getMessage());
        verify(applicationMapper, never()).insertApplication(any());
    }

    @Test
    @DisplayName("同作品空档期申请放行：同期无在途单时正常落库")
    void allowsApplicationWhenWorkPeriodIsFree()
    {
        when(applicationMapper.countWorkPeriodConflicts(anyLong(), any(), any(), any(), any())).thenReturn(0);
        when(applicationMapper.insertApplication(any())).thenAnswer(invocation ->
        {
            SysPromotionApplication row = invocation.getArgument(0);
            row.setApplyId(8801L);
            return 1;
        });

        assertEquals(8801L, service.apply(request(), 9102L));
        verify(applicationMapper).insertApplication(any());
    }
}
