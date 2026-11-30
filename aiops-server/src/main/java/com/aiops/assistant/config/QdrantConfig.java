package com.aiops.assistant.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.ResponseErrorHandler;
import org.springframework.web.client.RestTemplate;

/**
 * Qdrant 专用 HTTP 客户端，由业务层统一检查 HTTP 与 Qdrant 响应状态。
 */
@Configuration
public class QdrantConfig {

    @Bean
    public RestTemplate qdrantRestTemplate(QdrantProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(5000);
        factory.setReadTimeout(20000);

        RestTemplate restTemplate = new RestTemplate(factory);
        restTemplate.setErrorHandler(new ResponseErrorHandler() {
            @Override
            public boolean hasError(ClientHttpResponse response) {
                return false;
            }

            @Override
            public void handleError(ClientHttpResponse response) {
                // 交由 QdrantServiceImpl 统一处理
            }
        });

        if (properties.isAuthEnabled()) {
            final String apiKey = properties.getApiKey().trim();
            restTemplate.getInterceptors().add((request, body, execution) -> {
                request.getHeaders().set("api-key", apiKey);
                return execution.execute(request, body);
            });
        }
        return restTemplate;
    }
}
