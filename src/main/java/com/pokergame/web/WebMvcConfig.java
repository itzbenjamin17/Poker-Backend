package com.pokergame.web;

import com.pokergame.persistence.RecoveryStatus;
import java.util.List;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.support.WebDataBinderFactory;
import org.springframework.web.context.request.NativeWebRequest;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.method.support.ModelAndViewContainer;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring MVC configuration: the {@code @AuthenticationPrincipal PlayerPrincipal} argument and the recovery traffic
 * gate, which runs before every other filter.
 */
@Configuration
public class WebMvcConfig implements WebMvcConfigurer {

    /** Registers the gate that answers 503 until startup recovery has finished; it is always created. */
    @Bean
    FilterRegistrationBean<RecoveryTrafficGate> recoveryTrafficGate(RecoveryStatus recovery) {
        FilterRegistrationBean<RecoveryTrafficGate> registration =
                new FilterRegistrationBean<>(new RecoveryTrafficGate(recovery));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Override
    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
        resolvers.add(new PlayerPrincipalArgumentResolver());
    }

    /** Resolves a {@code @AuthenticationPrincipal PlayerPrincipal} parameter from the security context. */
    static class PlayerPrincipalArgumentResolver implements HandlerMethodArgumentResolver {

        @Override
        public boolean supportsParameter(MethodParameter parameter) {
            return parameter.hasParameterAnnotation(AuthenticationPrincipal.class)
                    && PlayerPrincipal.class.isAssignableFrom(parameter.getParameterType());
        }

        /** @throws UnauthorisedActionException if the request names no player */
        @Override
        public Object resolveArgument(MethodParameter parameter, ModelAndViewContainer mavContainer,
                NativeWebRequest webRequest, WebDataBinderFactory binderFactory) {
            return SecurityUtils.getPlayer(SecurityContextHolder.getContext().getAuthentication());
        }
    }
}
