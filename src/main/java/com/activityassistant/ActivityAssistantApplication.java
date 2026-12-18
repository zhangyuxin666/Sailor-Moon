// Spring Boot 启动类，兼容外部 Tomcat 的 WAR 部署。

package com.activityassistant;

import com.activityassistant.config.AppProperties;
import com.activityassistant.config.LoginMethodProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.web.servlet.support.SpringBootServletInitializer;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableConfigurationProperties({AppProperties.class, LoginMethodProperties.class})
public class ActivityAssistantApplication extends SpringBootServletInitializer {
    public static void main(String[] args) {
        SpringApplication.run(ActivityAssistantApplication.class, args);
    }

    @Override
    protected SpringApplicationBuilder configure(SpringApplicationBuilder application) {
        return application.sources(ActivityAssistantApplication.class);
    }
}
