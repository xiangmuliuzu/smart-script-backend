package com.smartscript.platform.trade;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.util.Map;
import org.apache.ibatis.builder.xml.XMLMapperBuilder;
import org.apache.ibatis.session.Configuration;
import org.junit.jupiter.api.Test;
import com.smartscript.platform.content.domain.SysWork;
import com.smartscript.platform.content.mapper.SysContentWorkMapper;
import com.smartscript.platform.trade.domain.SysInquiry;
import com.smartscript.platform.trade.domain.SysOrder;
import com.smartscript.platform.trade.mapper.SysInquiryMapper;
import com.smartscript.platform.trade.mapper.SysOrderMapper;

class WorkLastEditedMapperTest
{
    @Test
    void purchaseAndCreatorQueriesUseTheSameContentTimestamps() throws Exception
    {
        Configuration config = new Configuration();
        config.getTypeAliasRegistry().registerAlias(SysWork.class);
        parse(config, "mapper/trade/SysOrderMapper.xml");
        parse(config, "mapper/trade/SysInquiryMapper.xml");
        parse(config, "mapper/content/AppAiWriteRecordMapper.xml");
        parse(config, "mapper/content/SysContentWorkMapper.xml");

        var order = new SysOrder();
        order.setBuyerId(7L);
        var inquiry = new SysInquiry();
        inquiry.setBuyerId(7L);
        assertTimestampProjection(config, SysOrderMapper.class, "selectOrderList", order, "work_last_edited_at", "o.buyer_id = ?");
        var orderList = config.getMappedStatement(SysOrderMapper.class.getName() + ".selectOrderList");
        assertFalse(orderList.getBoundSql(order).getSql().contains("o.status in"));
        order.getParams().put("todoOnly", true);
        assertTrue(orderList.getBoundSql(order).getSql().contains("o.status in ('confirmed', 'paying', 'escrow_pending', 'delivering')"));
        var activity = config.getMappedStatement(SysOrderMapper.class.getName() + ".selectBuyerActivity").getBoundSql(Map.of("buyerId", 7L));
        assertTrue(activity.getSql().contains("o.buyer_id = ?") && activity.getSql().contains("i.buyer_id = ?"));
        assertTrue(activity.getSql().contains("order by activity.eventTime desc"));
        assertTimestampProjection(config, SysInquiryMapper.class, "selectInquiryList", inquiry, "work_last_edited_at", "i.buyer_id = ?");
        assertTimestampProjection(config, SysContentWorkMapper.class, "selectWorkListByAuthor", Map.of("authorId", 7L), "last_edited_at", "w.author_id = ?");
        var purchases = config.getMappedStatement(SysOrderMapper.class.getName() + ".selectBuyerPurchases")
                .getBoundSql(Map.of("buyerId", 7L, "filters", Map.of("purchaseStatus", "completed")));
        assertTrue(purchases.getSql().contains("where o.buyer_id = ?") && purchases.getSql().contains("where i.buyer_id = ?"));
        assertTrue(purchases.getSql().contains("not exists") && purchases.getSql().contains("limit 1"));
    }

    private static void assertTimestampProjection(Configuration config, Class<?> mapper, String method,
            Object query, String alias, String ownerFilter)
    {
        String sql = config.getMappedStatement(mapper.getName() + "." + method).getBoundSql(query).getSql();
        assertTrue(sql.contains("as " + alias));
        assertTrue(sql.contains(ownerFilter));
        assertTrue(sql.contains("from sys_work_chapter"));
        assertTrue(sql.contains("from sys_work_storyboard"));
        assertTrue(sql.contains("from sys_work_ledger"));
    }

    private static void parse(Configuration config, String resource) throws Exception
    {
        try (InputStream xml = WorkLastEditedMapperTest.class.getClassLoader().getResourceAsStream(resource))
        {
            assertNotNull(xml, resource);
            new XMLMapperBuilder(xml, config, resource, config.getSqlFragments()).parse();
        }
    }
}
