package com.smartcommerce.platform.security;

import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.context.annotation.Import;


@AutoConfiguration
@Import({ CallerProvider.class, ApiExceptionHandler.class })
public class PlatformSecurityAutoConfiguration {
}