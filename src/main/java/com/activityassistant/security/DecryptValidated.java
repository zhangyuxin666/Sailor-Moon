package com.activityassistant.security;

import java.lang.annotation.*;

@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface DecryptValidated {
    String pattern();
}
