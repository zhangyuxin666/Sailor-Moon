// 注册供服务间调用使用的 HTTP 客户端。

package com.activityassistant.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.web.client.RestClient;

@Configuration
public class HttpClientConfig {
    @Bean
    RestClient.Builder restClientBuilder(AppProperties properties, ObjectMapper mapper) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.httpTimeout());
        factory.setReadTimeout(properties.httpTimeout());
        // AI 和搜索客户端都使用 Jackson 2 的 JsonNode，避免自动选择类路径中的 Jackson 3。
        return RestClient.builder().requestFactory(factory)
                .configureMessageConverters(converters ->
                        converters.withJsonConverter(new MappingJackson2HttpMessageConverter(mapper)));
    }
}
