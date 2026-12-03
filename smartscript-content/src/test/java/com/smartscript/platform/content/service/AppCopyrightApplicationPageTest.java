package com.smartscript.platform.content.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import com.github.pagehelper.Page;
import com.github.pagehelper.PageHelper;
import com.smartscript.platform.content.domain.SysCopyrightApplication;
import com.smartscript.platform.content.dto.AppPageResult;
import com.smartscript.platform.content.dto.copyright.AppCopyrightApplicationDto;
import com.smartscript.platform.content.dto.copyright.AppCopyrightPayOrderDto;
import com.smartscript.platform.content.service.impl.AppCopyrightServiceImpl;
import org.junit.jupiter.api.Test;

class AppCopyrightApplicationPageTest
{
    @Test
    void pagesAcrossUnpaidOrdersAndApplicationsWithoutOverfillingOrSkippingRows()
    {
        Long owner = 7L;
        var applications = mock(ISysCopyrightApplicationService.class);
        var payments = mock(ICopyrightPayOrderService.class);
        var service = new AppCopyrightServiceImpl(applications, null, null, null, payments,
                mock(ICopyrightThirdPartyMessageService.class));

        when(payments.pageOpenPayOrders(owner, null, 0, 2))
                .thenReturn(AppPageResult.of(3, List.of(payment("PAY1"), payment("PAY2"))));
        when(payments.pageOpenPayOrders(owner, null, 2, 2))
                .thenReturn(AppPageResult.of(3, List.of(payment("PAY3"))));
        when(payments.pageOpenPayOrders(owner, null, 4, 2))
                .thenReturn(AppPageResult.of(3, List.of()));

        List<String> applicationNos = List.of("APP1", "APP2", "APP3", "APP4");
        when(applications.selectCopyrightApplicationList(any())).thenAnswer(call -> {
            Page<SysCopyrightApplication> page = PageHelper.getLocalPage();
            try
            {
                page.setTotal(applicationNos.size());
                if (page.getPageSize() > 0)
                {
                    applicationNos.stream().skip(page.getStartRow()).limit(page.getPageSize()).forEach(no -> {
                        var application = new SysCopyrightApplication();
                        application.setApplyNo(no);
                        page.add(application);
                    });
                }
                return page;
            }
            finally
            {
                PageHelper.clearPage();
            }
        });

        assertPage(service.getMyApplications(owner, null, null, 1, 2), 7, List.of("PAY1", "PAY2"));
        assertPage(service.getMyApplications(owner, null, null, 2, 2), 7, List.of("PAY3", "APP1"));
        assertPage(service.getMyApplications(owner, null, null, 3, 2), 7, List.of("APP2", "APP3"));
        assertPage(service.getMyApplications(owner, "unpaid", null, 2, 2), 3, List.of("PAY3"));
    }

    private static AppCopyrightPayOrderDto payment(String no)
    {
        var payment = new AppCopyrightPayOrderDto();
        payment.setPayNo(no);
        return payment;
    }

    private static void assertPage(AppPageResult<AppCopyrightApplicationDto> page, long total, List<String> numbers)
    {
        assertEquals(total, page.getTotal());
        assertEquals(numbers, page.getList().stream().map(AppCopyrightApplicationDto::getApplyNo).toList());
    }
}
