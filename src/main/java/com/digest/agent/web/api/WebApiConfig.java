package com.digest.agent.web.api;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebApiConfig implements WebMvcConfigurer {

    private final ApiRequestGuard requestGuard;

    public WebApiConfig(ApiRequestGuard requestGuard) {
        this.requestGuard = requestGuard;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(requestGuard).addPathPatterns("/api/**");
    }
}
