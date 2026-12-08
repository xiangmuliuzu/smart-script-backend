package com.smartscript.platform.content.service;

import org.springframework.stereotype.Component;
import com.smartscript.platform.identity.IdentityContext;
import com.smartscript.platform.identity.IdentityProvider;

/** 创作接口共用准入条件；每次请求读取当前实名状态，撤销实名后旧 Token 也不能继续创作。 */
@Component("contentAuthorAccess")
public class ContentAuthorAccess
{
    private final IdentityProvider identityProvider;

    public ContentAuthorAccess(IdentityProvider identityProvider)
    {
        this.identityProvider = identityProvider;
    }

    /** 创作准入只看实名认证：通过后即可创作，不再是单独审核的创作者资格。 */
    public boolean allowed()
    {
        IdentityContext identity = identityProvider.currentIdentity();
        return identity.isAuthenticated() && identity.isRealNameApproved();
    }
}
