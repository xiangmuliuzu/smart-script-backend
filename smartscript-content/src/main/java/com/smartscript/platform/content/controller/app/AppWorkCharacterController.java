package com.smartscript.platform.content.controller.app;

import java.util.List;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.smartscript.platform.api.AppApiResponse;
import com.smartscript.platform.content.dto.AppWorkCharacterDto;
import com.smartscript.platform.content.service.IAppChapterAuthorService;
import com.smartscript.platform.content.service.IAppWorkCharacterService;

/**
 * 作品角色与头像（作者侧）
 *
 * 路径：/api/v1/content/works/{workId}/characters
 *    GET    角色列表（角色表为空时先从 AI 台账「主要人物」惰性导入）
 *    POST   手动新增人物
 *    PUT    修改身份 / 简介（姓名以 AI 台账为准，不支持改名）
 *    PUT    /{characterId}/avatar  绑定预置或上传头像
 *    DELETE /{characterId}/avatar  移除头像
 *
 * 鉴权：App 凭证域私有接口，需登录；作品作者必须为当前身份，
 *       非本人 403、作品不存在 404（与台账接口同一套归属判定）。
 *
 * @author smartscript
 */
@RestController
@PreAuthorize("@contentAuthorAccess.allowed()")
@RequestMapping("/api/v1/content")
public class AppWorkCharacterController
{
    /** 作品不存在或已删除 */
    private static final int CODE_NOT_FOUND = 404;

    /** 非本人作品，无权操作 */
    private static final int CODE_FORBIDDEN = 403;

    /** 入参非法 */
    private static final int CODE_BAD_REQUEST = 400;

    private final IAppChapterAuthorService chapterService;

    private final IAppWorkCharacterService characterService;

    public AppWorkCharacterController(IAppChapterAuthorService chapterService,
            IAppWorkCharacterService characterService)
    {
        this.chapterService = chapterService;
        this.characterService = characterService;
    }

    @GetMapping("/works/{workId}/characters")
    public AppApiResponse<List<AppWorkCharacterDto>> list(@PathVariable Long workId)
    {
        Integer denied = deny(workId);
        if (denied != null)
        {
            return AppApiResponse.fail(denied, denied == CODE_NOT_FOUND ? "作品不存在" : "无权操作该作品");
        }
        return AppApiResponse.ok(characterService.listForAuthor(workId));
    }

    @PostMapping("/works/{workId}/characters")
    public AppApiResponse<AppWorkCharacterDto> add(@PathVariable Long workId,
            @RequestBody(required = false) Map<String, Object> body)
    {
        Integer denied = deny(workId);
        if (denied != null)
        {
            return AppApiResponse.fail(denied, denied == CODE_NOT_FOUND ? "作品不存在" : "无权操作该作品");
        }
        try
        {
            return AppApiResponse.ok(characterService.add(workId, str(body, "name"),
                    str(body, "alias"), str(body, "roleType"), str(body, "intro")));
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    @PutMapping("/works/{workId}/characters/{characterId}")
    public AppApiResponse<AppWorkCharacterDto> update(@PathVariable Long workId,
            @PathVariable Long characterId, @RequestBody(required = false) Map<String, Object> body)
    {
        Integer denied = deny(workId);
        if (denied != null)
        {
            return AppApiResponse.fail(denied, denied == CODE_NOT_FOUND ? "作品不存在" : "无权操作该作品");
        }
        try
        {
            AppWorkCharacterDto updated = characterService.update(workId, characterId,
                    str(body, "name"), str(body, "alias"), str(body, "roleType"),
                    str(body, "intro"));
            if (updated == null)
            {
                return AppApiResponse.fail(CODE_NOT_FOUND, "人物不存在");
            }
            return AppApiResponse.ok(updated);
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    /**
     * 绑定头像：body 传 presetId 表示预置头像，传 url 表示作者上传。
     */
    @PutMapping("/works/{workId}/characters/{characterId}/avatar")
    public AppApiResponse<AppWorkCharacterDto> bindAvatar(@PathVariable Long workId,
            @PathVariable Long characterId, @RequestBody(required = false) Map<String, Object> body)
    {
        Integer denied = deny(workId);
        if (denied != null)
        {
            return AppApiResponse.fail(denied, denied == CODE_NOT_FOUND ? "作品不存在" : "无权操作该作品");
        }
        Long presetId = longValue(body, "presetId");
        if (presetId != null && presetId > 0)
        {
            AppWorkCharacterDto updated = characterService.bindPreset(workId, characterId, presetId);
            if (updated == null)
            {
                return AppApiResponse.fail(CODE_BAD_REQUEST, "头像或人物不存在，请刷新后重试");
            }
            return AppApiResponse.ok(updated);
        }
        try
        {
            AppWorkCharacterDto updated = characterService.bindUpload(workId, characterId, str(body, "url"));
            if (updated == null)
            {
                return AppApiResponse.fail(CODE_NOT_FOUND, "人物不存在");
            }
            return AppApiResponse.ok(updated);
        }
        catch (IllegalArgumentException e)
        {
            return AppApiResponse.fail(CODE_BAD_REQUEST, e.getMessage());
        }
    }

    @DeleteMapping("/works/{workId}/characters/{characterId}/avatar")
    public AppApiResponse<AppWorkCharacterDto> removeAvatar(@PathVariable Long workId,
            @PathVariable Long characterId)
    {
        Integer denied = deny(workId);
        if (denied != null)
        {
            return AppApiResponse.fail(denied, denied == CODE_NOT_FOUND ? "作品不存在" : "无权操作该作品");
        }
        AppWorkCharacterDto updated = characterService.clearAvatar(workId, characterId);
        if (updated == null)
        {
            return AppApiResponse.fail(CODE_NOT_FOUND, "人物不存在");
        }
        return AppApiResponse.ok(updated);
    }

    /** 归属校验：返回 null 表示放行，否则返回要下发的错误码。 */
    private Integer deny(Long workId)
    {
        int access = chapterService.resolveWorkAccess(workId);
        if (access == IAppChapterAuthorService.ACCESS_NOT_FOUND)
        {
            return CODE_NOT_FOUND;
        }
        if (access == IAppChapterAuthorService.ACCESS_DENIED)
        {
            return CODE_FORBIDDEN;
        }
        return null;
    }

    private static String str(Map<String, Object> body, String key)
    {
        if (body == null)
        {
            return null;
        }
        Object value = body.get(key);
        return value == null ? null : String.valueOf(value);
    }

    private static Long longValue(Map<String, Object> body, String key)
    {
        String text = str(body, key);
        if (text == null || text.trim().isEmpty())
        {
            return null;
        }
        try
        {
            return Long.valueOf(text.trim());
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }
}
