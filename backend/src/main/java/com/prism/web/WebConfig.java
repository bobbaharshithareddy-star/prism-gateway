package com.prism.web;

import com.prism.gateway.PrismHeaders;
import java.util.ArrayList;
import java.util.List;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final PrismProperties props;

    public WebConfig(PrismProperties props) {
        this.props = props;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new AdminTokenInterceptor(props.adminToken())).addPathPatterns("/admin/**");
    }

    /** Lets the console (or any browser client) read the x-prism-* headers cross-origin. */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        List<String> exposed = new ArrayList<>(List.of(PrismHeaders.ALL));
        exposed.add("Retry-After");
        registry.addMapping("/**")
                .allowedOrigins(props.corsOrigins().toArray(String[]::new))
                .allowedMethods("GET", "POST", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                .exposedHeaders(exposed.toArray(String[]::new));
    }
}
