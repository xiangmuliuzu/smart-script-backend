package com.smartscript.platform.content.service.impl;

import static com.smartscript.platform.content.service.impl.StructuredWritingJson.*;
import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 作品资料整段整理（section=all / 无人物 key）时，AI 只返回文本字段，
 * 生成图与证件照存在资料会话里：合并必须按 key / 名称把用户已有资产带回，
 * 否则一次「让 AI 重新整理」就把三视图全部抹掉（单条整理走 deepCopy 天然保留）。
 */
class BlueprintStructureAssetMediaTest
{
    private ObjectNode seedBlueprint()
    {
        ObjectNode blueprint = object();
        BlueprintStructure.mergeRoster(blueprint, parse("""
                {"characters":[{"name":"阿甲","role":"记者"},{"name":"阿乙","role":"编辑"}],
                 "items":[{"name":"钥匙"}],"relations":[]}
                """), object());
        ObjectNode first = (ObjectNode) blueprint.path("characters").get(0);
        first.set("threeViewUrls", parse("{\"front\":\"/profile/a-front.jpg\",\"side\":\"/profile/a-side.jpg\"}"));
        first.put("portraitUrl", "/profile/a-idphoto.jpg");
        ObjectNode item = (ObjectNode) blueprint.path("items").get(0);
        item.set("threeViewUrls", parse("{\"front\":\"/profile/k-front.jpg\"}"));
        item.put("imageUrl", "/profile/k-front.jpg");
        return blueprint;
    }

    /** 会话里的条目编号由合并方生成，测试按实际值回填到模拟的 AI 返回里。 */
    private String entryKey(ObjectNode blueprint, String path)
    {
        return blueprint.at(path + "/key").asText();
    }

    @Test
    void wholeSectionRegenerationKeepsCharacterImages()
    {
        ObjectNode blueprint = seedBlueprint();
        String keyA = entryKey(blueprint, "/characters/0");
        BlueprintStructure.merge(blueprint, "characters", null, parse("""
                {"characters":[{"key":"KEYA","name":"阿甲","role":"调查记者","goal":"查出真相"},{"name":"阿乙","role":"主编"}]}
                """.replace("KEYA", keyA)).path("characters"));
        assertEquals("调查记者", blueprint.at("/characters/0/role").asText());
        assertEquals(keyA, blueprint.at("/characters/0/key").asText());
        assertEquals("/profile/a-front.jpg", blueprint.at("/characters/0/threeViewUrls/front").asText());
        assertEquals("/profile/a-side.jpg", blueprint.at("/characters/0/threeViewUrls/side").asText());
        assertEquals("/profile/a-idphoto.jpg", blueprint.at("/characters/0/portraitUrl").asText());
        assertTrue(blueprint.at("/characters/1/threeViewUrls").isMissingNode(), "原本没有图的条目不造假值");
    }

    @Test
    void renamedCharacterKeepsImagesThroughKey()
    {
        ObjectNode blueprint = seedBlueprint();
        String keyA = entryKey(blueprint, "/characters/0");
        BlueprintStructure.merge(blueprint, "characters", null, parse("""
                {"characters":[{"key":"KEYA","name":"阿甲改名","role":"记者"},{"name":"阿乙"}]}
                """.replace("KEYA", keyA)).path("characters"));
        assertEquals("阿甲改名", blueprint.at("/characters/0/name").asText());
        assertEquals(keyA, blueprint.at("/characters/0/key").asText(), "按 key 找回旧条目，改名不换编号");
        assertEquals("/profile/a-idphoto.jpg", blueprint.at("/characters/0/portraitUrl").asText());
        assertEquals("/profile/a-front.jpg", blueprint.at("/characters/0/threeViewUrls/front").asText());
    }

    @Test
    void itemImagesSurviveWholeSectionRegeneration()
    {
        ObjectNode blueprint = seedBlueprint();
        String itemKey = entryKey(blueprint, "/items/0");
        BlueprintStructure.merge(blueprint, "items", null, parse("""
                {"items":[{"key":"KEYA","name":"铜钥匙","state":"被带走"},{"name":"新道具","state":"未出场"}]}
                """.replace("KEYA", itemKey)).path("items"));
        assertEquals("被带走", blueprint.at("/items/0/state").asText());
        assertEquals(itemKey, blueprint.at("/items/0/key").asText());
        assertEquals("/profile/k-front.jpg", blueprint.at("/items/0/imageUrl").asText());
        assertEquals("/profile/k-front.jpg", blueprint.at("/items/0/threeViewUrls/front").asText());
        assertTrue(blueprint.at("/items/1/imageUrl").isMissingNode(), "新增条目不带别人的图");
    }

    @Test
    void rosterRegenerationKeepsImagesFromPrevious()
    {
        ObjectNode previous = seedBlueprint();
        ObjectNode target = object();
        BlueprintStructure.mergeRoster(target, parse("""
                {"characters":[{"name":"阿甲","role":"深度报道记者"},{"name":"阿乙"}],
                 "items":[{"name":"钥匙","state":"在案"}],"relations":[]}
                """), previous);
        assertEquals("/profile/a-front.jpg", target.at("/characters/0/threeViewUrls/front").asText());
        assertEquals("/profile/a-idphoto.jpg", target.at("/characters/0/portraitUrl").asText());
        assertEquals("在案", target.at("/items/0/state").asText());
        assertEquals("/profile/k-front.jpg", target.at("/items/0/imageUrl").asText());
        assertEquals(previous.at("/characters/0/key").asText(), target.at("/characters/0/key").asText());
    }
}
