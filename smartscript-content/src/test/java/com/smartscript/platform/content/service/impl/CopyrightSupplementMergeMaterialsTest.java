package com.smartscript.platform.content.service.impl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 补正材料合并：两段 JSON 数组必须合并为单个数组，存量拼接双段文本也要能拆开合并。 */
class CopyrightSupplementMergeMaterialsTest
{
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private static final String ONE_FILE =
            "[{\"url\":\"/profile/upload/long_text_111.docx\",\"filename\":\"附件6.1.docx\",\"fileType\":\"document\"}]";
    private static final String ANOTHER_FILE =
            "[{\"url\":\"/profile/upload/long_text_222.docx\",\"filename\":\"补充说明.pdf\",\"fileType\":\"pdf\"}]";

    @Test
    void mergesTwoJsonArraysIntoOne() throws Exception
    {
        String merged = CopyrightThirdPartyMessageServiceImpl.mergeMaterials(ONE_FILE, ANOTHER_FILE);

        JsonNode node = MAPPER.readTree(merged);
        assertTrue(node.isArray());
        assertEquals(2, node.size());
        assertEquals("附件6.1.docx", node.get(0).get("filename").asText());
        assertEquals("补充说明.pdf", node.get(1).get("filename").asText());
    }

    @Test
    void splitsLegacyMarkerConcatenatedValue() throws Exception
    {
        String legacy = ONE_FILE + "\n--- supplement ---\n" + ANOTHER_FILE;

        String merged = CopyrightThirdPartyMessageServiceImpl.mergeMaterials(legacy, "");

        JsonNode node = MAPPER.readTree(merged);
        assertTrue(node.isArray());
        assertEquals(2, node.size());
    }

    @Test
    void blankSidesNormalizeToSingleArray() throws Exception
    {
        String merged = CopyrightThirdPartyMessageServiceImpl.mergeMaterials("", ANOTHER_FILE);

        JsonNode node = MAPPER.readTree(merged);
        assertTrue(node.isArray());
        assertEquals(1, node.size());
        assertEquals("补充说明.pdf", node.get(0).get("filename").asText());
    }

    @Test
    void legacyCommaUrlsAreKeptAsItems() throws Exception
    {
        String merged = CopyrightThirdPartyMessageServiceImpl.mergeMaterials("/profile/a.pdf,/profile/b.pdf", "");

        JsonNode node = MAPPER.readTree(merged);
        assertTrue(node.isArray());
        assertEquals(2, node.size());
        assertEquals("/profile/a.pdf", node.get(0).asText());
    }
}
