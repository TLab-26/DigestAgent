package com.digest.agent.web.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.HashSet;
import java.util.Set;

@Component
public class ApiRequestGuard implements HandlerInterceptor {

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!(handler instanceof HandlerMethod handlerMethod)) {
            return true;
        }
        if ("GET".equals(request.getMethod()) && request.getContentLengthLong() > 0) {
            throw ApiException.validation("body", "Тело запроса не поддерживается.");
        }
        Set<String> declared = declaredParameters(handlerMethod);
        var names = request.getParameterNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (!declared.contains(name)) {
                throw ApiException.validation(name, "Неизвестный параметр запроса.");
            }
        }
        return true;
    }

    private Set<String> declaredParameters(HandlerMethod handlerMethod) {
        Set<String> names = new HashSet<>();
        for (var parameter : handlerMethod.getMethodParameters()) {
            RequestParam annotation = parameter.getParameterAnnotation(RequestParam.class);
            if (annotation == null) {
                continue;
            }
            String name = annotation.name().isEmpty() ? parameter.getParameterName() : annotation.name();
            if (name != null) {
                names.add(name);
            }
        }
        return names;
    }
}
