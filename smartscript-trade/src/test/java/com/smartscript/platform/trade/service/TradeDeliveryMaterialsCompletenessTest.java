package com.smartscript.platform.trade.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.smartscript.platform.trade.domain.SysDelivery;
import com.smartscript.platform.trade.domain.SysDeliveryFile;
import com.smartscript.platform.trade.domain.SysOrder;
import com.smartscript.platform.trade.mapper.SysDeliveryFileMapper;
import com.smartscript.platform.trade.mapper.SysDeliveryMapper;

/**
 * 交割三件完整性：作品源文件 source、授权文档 doc 必传；有版权证书（certNo 非空）时 cert 同样必传；
 * 缺件在卖方上传与买方确认收货（prepareForComplete 复验已落库文件）两道门均被拒绝。
 */
class TradeDeliveryMaterialsCompletenessTest
{
    private static final long DELIVERY_ID = 9L;
    private static final long ORDER_ID = 77L;
    private static final long SELLER_ID = 1L;
    private static final long BUYER_ID = 2L;

    private SysDeliveryMapper deliveryMapper;
    private SysDeliveryFileMapper deliveryFileMapper;
    private TradeOrderService orderService;
    private TradeDeliveryService deliveryService;

    @BeforeEach
    void setUp()
    {
        deliveryMapper = mock(SysDeliveryMapper.class);
        deliveryFileMapper = mock(SysDeliveryFileMapper.class);
        orderService = mock(TradeOrderService.class);

        deliveryService = new TradeDeliveryService();
        ReflectionTestUtils.setField(deliveryService, "deliveryMapper", deliveryMapper);
        ReflectionTestUtils.setField(deliveryService, "deliveryFileMapper", deliveryFileMapper);
        ReflectionTestUtils.setField(deliveryService, "orderService", orderService);
        ReflectionTestUtils.setField(deliveryService, "notifyService", mock(TradeNotifyService.class));
    }

    private SysDelivery delivery(String certNo)
    {
        SysDelivery delivery = new SysDelivery();
        delivery.setDeliveryId(DELIVERY_ID);
        delivery.setOrderId(ORDER_ID);
        delivery.setSellerId(SELLER_ID);
        delivery.setBuyerId(BUYER_ID);
        delivery.setCertNo(certNo);
        delivery.setStatus(SysDelivery.STATUS_PENDING_UPLOAD);
        return delivery;
    }

    private Map<String, Object> file(String type)
    {
        Map<String, Object> item = new HashMap<>();
        item.put("fileName", "材料-" + type + ".dat");
        item.put("fileType", type);
        item.put("fileUrl", "/profile/upload/" + type + ".dat");
        item.put("fileSize", 128L);
        return item;
    }

    private SysDeliveryFile storedFile(String type)
    {
        SysDeliveryFile file = new SysDeliveryFile();
        file.setFileType(type);
        file.setFileName("材料-" + type + ".dat");
        file.setFileUrl("/profile/upload/" + type + ".dat");
        return file;
    }

    @Test
    @DisplayName("只传源文件：缺授权文档与版权证书被拒绝上传")
    void sourceOnlyRejectedWhenCertRequired()
    {
        SysDelivery delivery = delivery("CERT-2026-001");
        when(deliveryMapper.selectDeliveryById(DELIVERY_ID)).thenReturn(delivery);

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> deliveryService.uploadDelivery(DELIVERY_ID, SELLER_ID,
                        List.of(file("source")), null));
        assertTrue(e.getMessage().contains("交割材料不完整"), e.getMessage());
        assertTrue(e.getMessage().contains("授权文档（fileType=doc）"), e.getMessage());
        assertTrue(e.getMessage().contains("版权证书（fileType=cert）"), e.getMessage());
    }

    @Test
    @DisplayName("源文件+授权文档齐全、缺版权证书：有证书作品仍被拒绝")
    void missingCertRejectedWhenCertRequired()
    {
        SysDelivery delivery = delivery("CERT-2026-001");
        when(deliveryMapper.selectDeliveryById(DELIVERY_ID)).thenReturn(delivery);

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> deliveryService.uploadDelivery(DELIVERY_ID, SELLER_ID,
                        List.of(file("source"), file("doc")), null));
        assertTrue(e.getMessage().contains("版权证书（fileType=cert）"), e.getMessage());
    }

    @Test
    @DisplayName("三件齐全可提交")
    void completeMaterialsAccepted()
    {
        SysDelivery delivery = delivery("CERT-2026-001");
        when(deliveryMapper.selectDeliveryById(DELIVERY_ID)).thenReturn(delivery);

        assertDoesNotThrow(() -> deliveryService.uploadDelivery(DELIVERY_ID, SELLER_ID,
                List.of(file("source"), file("doc"), file("cert")), null));
    }

    @Test
    @DisplayName("无版权作品无需版权证书：源文件+授权文档可提交")
    void noCertWorksWithoutCertFile()
    {
        SysDelivery delivery = delivery(null);
        when(deliveryMapper.selectDeliveryById(DELIVERY_ID)).thenReturn(delivery);

        assertDoesNotThrow(() -> deliveryService.uploadDelivery(DELIVERY_ID, SELLER_ID,
                List.of(file("source"), file("doc")), null));
    }

    @Test
    @DisplayName("确认收货前复验：存量缺件单不得完成交割")
    void prepareForCompleteRejectsIncompleteStoredFiles()
    {
        SysOrder order = new SysOrder();
        order.setOrderId(ORDER_ID);
        order.setStatus(TradeOrderService.ORDER_STATUS_DELIVERING);
        SysDelivery delivery = delivery("CERT-2026-001");
        delivery.setStatus(SysDelivery.STATUS_PENDING_CONFIRM);
        when(orderService.selectOrderById(ORDER_ID)).thenReturn(order);
        when(deliveryMapper.selectDeliveryByOrderId(ORDER_ID)).thenReturn(delivery);
        when(deliveryFileMapper.selectFilesByDeliveryId(DELIVERY_ID))
                .thenReturn(List.of(storedFile("source"), storedFile("doc")));

        RuntimeException e = assertThrows(RuntimeException.class,
                () -> deliveryService.prepareForComplete(ORDER_ID));
        assertTrue(e.getMessage().contains("版权证书（fileType=cert）"), e.getMessage());
    }
}
