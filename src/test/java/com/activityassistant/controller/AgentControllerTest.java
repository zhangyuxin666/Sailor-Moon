package com.activityassistant.controller;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.AgentDraftService;
import com.activityassistant.service.AuthService;
import com.activityassistant.service.LogService;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AgentControllerTest {
    private final AgentDraftService drafts = mock(AgentDraftService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new AgentController(drafts))
            .setMessageConverters(new MappingJackson2HttpMessageConverter(
                    new ObjectMapper().setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE)))
            .setControllerAdvice(new ApiExceptionHandler(mock(LogService.class), mock(AuthService.class))).build();
    private final AccountPrincipal account = new AccountPrincipal("a1", "manager", "Manager", null,
            "manager", "active", "", 0);
    private final UsernamePasswordAuthenticationToken auth = new UsernamePasswordAuthenticationToken(account, null);

    @Test
    void routesMultipartAndJsonToTheSameActivityEntryPoint() throws Exception {
        String url = "/agent/drafts/activities/generate";
        String request = "生成读书分享会报名表";
        var file = new MockMultipartFile("document", "通知.txt", "text/plain",
                "读书分享会，地点 A302".getBytes(StandardCharsets.UTF_8));
        when(drafts.generateActivity(account, "c1", request, file)).thenReturn(Map.of("id", "with-reference"));
        when(drafts.generateActivity(account, "c1", request)).thenReturn(Map.of("id", "plain"));

        mvc.perform(multipart(url).file(file).param("class_id", "c1").param("text", request).principal(auth))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value("with-reference"));
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).principal(auth)
                        .content("""
                                {"class_id":"c1","text":"生成读书分享会报名表"}
                                """))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value("plain"));
    }
}
