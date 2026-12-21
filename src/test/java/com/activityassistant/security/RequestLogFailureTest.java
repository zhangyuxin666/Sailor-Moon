package com.activityassistant.security;

import com.activityassistant.service.LogService;
import com.activityassistant.service.LoginLogService;
import com.activityassistant.support.TraceContext;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.transaction.CannotCreateTransactionException;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RequestLogFailureTest {
    private final LogService logs = mock(LogService.class, invocation -> {
        throw new CannotCreateTransactionException("pool timeout");
    });

    @Test void unavailableLoginLogTransactionDoesNotOverrideResult() {
        var loginLogs = new LoginLogService(logs);
        assertThatCode(() -> loginLogs.success("a", "org", "user", "local", "test")).doesNotThrowAnyException();
        assertThatCode(() -> loginLogs.failure(null, null, "user", "local", "test", "RATE_LIMITED"))
                .doesNotThrowAnyException();
        verify(logs).recordLogin("unavailable", "org", "a", "user", "local", "test", true, null);
        verify(logs).recordLogin("unavailable", null, null, "user", "local", "test", false, "RATE_LIMITED");
    }

    @Test void preservesBusinessFailureAndClearsTraceWhenLogPoolUnavailable() {
        var filter = new RequestLogFilter(logs);
        var request = new MockHttpServletRequest("GET", "/notifications");
        var error = new ServletException("business failure");
        assertThatThrownBy(() -> filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> {
            assertThat(TraceContext.current()).isNotBlank();
            throw error;
        })).isSameAs(error);
        assertThat(TraceContext.current()).isNull();
        assertThat(mockingDetails(logs).getInvocations()).hasSize(1);
    }
}
