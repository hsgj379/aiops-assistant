package com.aiops.assistant.config;

import com.aiops.assistant.common.Result;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Spring Security 5.7 风格（SecurityFilterChain）配置：无状态 JWT 认证。
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

    private static final String DEFAULT_ALLOWED_ORIGIN_PATTERNS =
            "http://localhost:*,http://127.0.0.1:*";

    private final JwtAuthFilter jwtAuthFilter;
    private final ObjectMapper objectMapper;
    private final String allowedOriginPatterns;

    public SecurityConfig(JwtAuthFilter jwtAuthFilter, ObjectMapper objectMapper,
                          @Value("${aiops.cors.allowed-origin-patterns:" + DEFAULT_ALLOWED_ORIGIN_PATTERNS + "}")
                          String allowedOriginPatterns) {
        this.jwtAuthFilter = jwtAuthFilter;
        this.objectMapper = objectMapper;
        this.allowedOriginPatterns = allowedOriginPatterns;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    /**
     * 全局唯一的 CORS 配置来源。
     *
     * <p>刻意命名为 {@code corsConfigurationSource}：Spring Security 的 {@code CorsConfigurer}
     * 先查名为 {@code corsFilter} 的 Bean，取不到才用本 Bean。曾经存在的
     * {@code WebMvcConfig#corsFilter()}（通配 Origin + credentials）会遮蔽本配置，
     * 使任意站点可带凭证跨域，该类已删除且不再允许出现同名 Bean。
     */
    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration cfg = new CorsConfiguration();
        cfg.setAllowCredentials(true);
        // 不再使用 allowedOriginPattern("*") + allowCredentials(true)：那等于允许任意网页携带凭证跨域访问。
        // 默认仅放行本机开发 / 预览来源；部署到自定义域名时通过 CORS_ALLOWED_ORIGIN_PATTERNS 显式配置。
        cfg.setAllowedOriginPatterns(parseOriginPatterns(allowedOriginPatterns));
        cfg.addAllowedHeader("*");
        cfg.addAllowedMethod("*");
        cfg.addExposedHeader("Authorization");
        cfg.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cfg);
        return source;
    }

    /**
     * 解析并校验允许跨域的来源模式。
     *
     * <p>安全约束：{@code allowCredentials(true)} 与"任意来源"组合会把任何网页都升级为
     * "可携带用户 Cookie / Token 的合法来源"，因此这里对裸通配 {@code *} 直接启动失败，
     * 而不是悄悄放行。{@code https://*.example.com} 这类带后缀的模式仍然允许。
     */
    private static List<String> parseOriginPatterns(String raw) {
        List<String> patterns = new ArrayList<String>();
        if (raw != null) {
            for (String part : raw.split(",")) {
                String trimmed = part.trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                if (isWildcardOrigin(trimmed)) {
                    throw new IllegalStateException(
                            "CORS_ALLOWED_ORIGIN_PATTERNS 不能配置为通配全部主机（*、*://*、http://* 等）："
                                    + "允许任意来源携带凭证跨域，请改成具体的域名或域名前缀模式（如 https://ops.example.com）");
                }
                patterns.add(trimmed);
            }
        }
        if (patterns.isEmpty()) {
            for (String part : DEFAULT_ALLOWED_ORIGIN_PATTERNS.split(",")) {
                patterns.add(part.trim());
            }
        }
        return patterns;
    }

    /**
     * 判定模式是否"主机段为通配"。
     *
     * <p>只拦裸 {@code *} 是不够的：{@code http://*}、{@code *://*}、{@code *:*} 同样匹配任意主机，
     * 与 {@code allowCredentials(true)} 组合就是任意网页都能带凭证跨域。这里按 scheme/host 拆分判断，
     * 允许 {@code http://localhost:*}（host 段不是单独的通配符）。
     */
    static boolean isWildcardOrigin(String pattern) {
        if (pattern == null) {
            return true;
        }
        String value = pattern.trim();
        if (value.isEmpty()) {
            return true;
        }
        int schemeEnd = value.indexOf("://");
        if (schemeEnd < 0) {
            // 没有 scheme：只允许 "host:port" 形式且主机段不是单一通配符
            int colon = value.lastIndexOf(':');
            String host = colon < 0 ? value : value.substring(0, colon);
            return "*".equals(host) || "*".equals(value);
        }
        String host = value.substring(schemeEnd + 3);
        int pathStart = host.indexOf('/');
        if (pathStart >= 0) {
            host = host.substring(0, pathStart);
        }
        int portColon = host.indexOf(':');
        if (portColon >= 0) {
            host = host.substring(0, portColon);
        }
        return "*".equals(host) || host.isEmpty();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf().disable()
                .cors().and()
                .sessionManagement().sessionCreationPolicy(SessionCreationPolicy.STATELESS).and()
                .authorizeRequests()
                    .antMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                    .antMatchers("/api/auth/register", "/api/auth/login", "/api/health", "/api/webhook/**").permitAll()
                    .antMatchers("/actuator/health", "/actuator/info", "/actuator/prometheus").permitAll()
                    .anyRequest().authenticated()
                    .and()
                .exceptionHandling()
                    .authenticationEntryPoint((request, response, ex) ->
                            writeJson(response, HttpServletResponse.SC_UNAUTHORIZED, "未认证或登录状态已失效"))
                    .accessDeniedHandler((request, response, ex) ->
                            writeJson(response, HttpServletResponse.SC_FORBIDDEN, "无权访问"))
                    .and()
                .formLogin().disable()
                .httpBasic().disable()
                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }

    private void writeJson(HttpServletResponse response, int status, String message) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding("UTF-8");
        response.setContentType("application/json;charset=UTF-8");
        objectMapper.writeValue(response.getWriter(), Result.fail(status, message));
    }
}
