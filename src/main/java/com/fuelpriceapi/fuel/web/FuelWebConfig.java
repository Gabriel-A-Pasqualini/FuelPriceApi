package com.fuelpriceapi.fuel.web;

import com.fuelpriceapi.fuel.FuelProperties;
import com.fuelpriceapi.fuel.importing.ImportCoordinator;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@EnableConfigurationProperties(FuelProperties.class)
public class FuelWebConfig implements WebMvcConfigurer {

    private final FuelProperties properties;
    private final ImportKeyInterceptor importKeyInterceptor;

    public FuelWebConfig(FuelProperties properties, ImportKeyInterceptor importKeyInterceptor) {
        this.properties = properties;
        this.importKeyInterceptor = importKeyInterceptor;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(importKeyInterceptor).addPathPatterns("/api/v1/imports/**");
    }

    /** Needed by the Flutter web build; native apps do not use CORS. Read-only methods only. */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/api/**")
                .allowedOriginPatterns(properties.cors().allowedOrigins().toArray(String[]::new))
                .allowedMethods("GET");
    }

    @RestControllerAdvice(basePackages = "com.fuelpriceapi.fuel")
    static class Errors {
        @ExceptionHandler({IllegalArgumentException.class, MissingServletRequestParameterException.class,
                MethodArgumentTypeMismatchException.class})
        ProblemDetail badRequest(Exception e) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, e.getMessage());
        }

        @ExceptionHandler(NotFoundException.class)
        ProblemDetail notFound(NotFoundException e) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
        }

        @ExceptionHandler(ImportCoordinator.BusyException.class)
        ProblemDetail busy(ImportCoordinator.BusyException e) {
            return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
        }
    }
}
