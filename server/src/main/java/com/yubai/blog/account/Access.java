package com.yubai.blog.account;

import java.lang.annotation.*;

@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
public @interface Access {
    boolean anonymous() default false;
    AccountService.Role[] roles() default {};
}
