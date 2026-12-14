// 验证首页跳转、缓存策略及登录页面 HTML 响应。

package com.activityassistant.controller;

import com.activityassistant.service.DatabaseHealthService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class PageControllerTest {
    private final PageController controller = new PageController(mock(DatabaseHealthService.class));

    @Test
    void anonymousRootRedirectsWithoutCaching() {
        var response = controller.root(null);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(response.getHeaders().getLocation()).hasPath("/login");
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    }

    @Test
    void loginPageIsServedAsHtml() {
        var response = controller.spaPage();
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType()).hasToString("text/html");
        assertThat(response.getBody()).isNotNull();
    }
}
