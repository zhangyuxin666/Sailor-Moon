package com.activityassistant.controller;

import com.activityassistant.support.ApiException;
import com.activityassistant.service.AuthService;
import com.activityassistant.service.LogService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.mockito.Mockito.mock;
import static org.assertj.core.api.Assertions.*;

class ApiExceptionHandlerTest {
    private final HttpServletRequest request = mock(HttpServletRequest.class);
    private final ApiExceptionHandler handler = new ApiExceptionHandler(mock(LogService.class), mock(AuthService.class));
    @Test void unexpectedErrorsAlwaysReturnSafeNonemptyMessages() {
        for (String raw : new String[]{"", "   ", "Authorization: Bearer fake-secret postgresql://fake-password"}) {
            var response = handler.unexpected(new RuntimeException(raw), request);
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat((String) response.getBody().get("detail")).isNotBlank()
                    .doesNotContain("fake-secret", "fake-password", "Bearer", "postgresql");
        }
    }
    @Test void businessErrorsKeepActionableClientDetailsAndHideUpstreamFailures() {
        var failure = handler.api(new ApiException(HttpStatus.BAD_GATEWAY, "https://ai.invalid?token=fake-secret"), request);
        assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.BAD_GATEWAY);
        assertThat((String) failure.getBody().get("detail")).doesNotContain("https:", "fake-secret");
        assertThat(handler.api(ApiException.badRequest("仍需补充信息：集合地点"), request).getBody())
                .containsEntry("detail", "仍需补充信息：集合地点");
    }
}
