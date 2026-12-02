package com.smartshop.security;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/** 在接口进入业务代码前，复核已认证账号的当前状态和角色。 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
public @interface RequireActiveAccount {
    /** Agent 回调还需要先验证内部服务凭证。 */
    boolean internal() default false;
}
