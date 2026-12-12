package com.smartscript.platform.trade.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.math.BigDecimal;
import java.util.Date;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import com.ruoyi.common.exception.ServiceException;
import com.smartscript.platform.trade.domain.SysQuote;
import com.smartscript.platform.trade.mapper.SysQuoteMapper;

class TradeQuoteConsistencyTest {
    @Test void rejectsInvalidPriceEvenWithoutNegotiationLimits() {
        assertThrows(ServiceException.class, () -> TradeQuoteService.validatePrice(null));
        for (String value : new String[]{"0", "-1", "0.001", "10000000000"}) {
            assertThrows(ServiceException.class, () -> TradeQuoteService.validatePrice(new BigDecimal(value)));
        }
        TradeQuoteService.validatePrice(new BigDecimal("0.010"));
        TradeQuoteService.validatePrice(new BigDecimal("9999999999.99"));
    }

    @Test void staleConfirmationCannotAdvanceTheOrder() {
        TradeQuoteService service = new TradeQuoteService();
        var mapper = mock(SysQuoteMapper.class);
        ReflectionTestUtils.setField(service, "quoteMapper", mapper);
        var quote = new SysQuote();
        quote.setQuoterRole("seller");
        quote.setStatus("pending");
        quote.setPrice(new BigDecimal("120.00"));
        quote.setUpdateTime(new Date());
        when(mapper.selectQuoteForUpdate(7L)).thenReturn(quote);
        assertEquals(409, assertThrows(ServiceException.class,
                () -> service.acceptQuote(7L, "buyer", new BigDecimal("100.00"))).getCode());
        assertThrows(ServiceException.class, () -> service.acceptQuote(7L, "buyer"));
        verify(mapper, times(2)).selectQuoteForUpdate(7L);
        verifyNoMoreInteractions(mapper);
    }

    @Test void acceptedQuoteCannotBeEdited() {
        var service = new TradeQuoteService();
        var mapper = mock(SysQuoteMapper.class);
        ReflectionTestUtils.setField(service, "quoteMapper", mapper);
        var quote = new SysQuote();
        quote.setStatus("accepted");
        when(mapper.selectQuoteForUpdate(7L)).thenReturn(quote);
        assertThrows(RuntimeException.class, () -> service.modifyQuote(7L, new SysQuote(), "seller"));
        verify(mapper, never()).updateQuote(any());
    }
}
