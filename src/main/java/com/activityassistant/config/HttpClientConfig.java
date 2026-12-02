// 注册供服务间调用使用的 HTTP 客户端。

package com.activityassistant.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class HttpClientConfig {
    @Bean
    RestClient.Builder restClientBuilder(AppProperties properties) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.httpTimeout());
        factory.setReadTimeout(properties.httpTimeout());
        return RestClient.builder().requestFactory(factory);
    }
}
