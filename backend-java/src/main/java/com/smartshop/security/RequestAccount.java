package com.smartshop.security;

import com.smartshop.service.AuthService.User;
import org.springframework.stereotype.Component;
import org.springframework.web.context.annotation.RequestScope;

/** 保存切面查到的账号，供同一请求中的 Controller 使用。 */
@Component
@RequestScope
public class RequestAccount {
    private User user;

    void setUser(User user) {
        this.user = user;
    }

    public User user() {
        if (user == null) {
            throw new IllegalStateException("当前接口尚未复核账号，请检查 @RequireActiveAccount 配置");
        }
        return user;
    }
}
