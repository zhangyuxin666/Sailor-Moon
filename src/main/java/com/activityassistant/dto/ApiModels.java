// 定义 HTTP 请求 DTO 和校验规则。

package com.activityassistant.dto;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.io.IOException;
import java.util.List;
import java.util.Map;

public final class ApiModels {
    private ApiModels() {}

    public record BootstrapRequest(
            @NotBlank @Size(min = 3, max = 40) String username,
            @NotBlank @Size(min = 1, max = 40) String displayName,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Size(min = 1, max = 80) String organizationName,
            boolean acceptPrivacy,
            @JsonDeserialize(using = AppearanceIndexReader.class) @Min(0) @Max(8) Integer appearanceIndex) {
        public BootstrapRequest(String username, String displayName, String password, String organizationName,
                                boolean acceptPrivacy) {
            this(username, displayName, password, organizationName, acceptPrivacy, null);
        }
        public BootstrapRequest {
            if (organizationName == null || organizationName.isBlank()) organizationName = "我的组织";
        }
    }

    public record LoginRequest(@NotBlank String username, @NotBlank String password) {}
    public record RegisterRequest(
            @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{3,40}") String username,
            @NotBlank @Size(max = 40) String displayName,
            @NotBlank @Size(min = 8, max = 128) String password,
            @NotBlank @Pattern(regexp = "manager|participant") String role,
            @Size(max = 80) String organizationName,
            boolean acceptPrivacy,
            @JsonDeserialize(using = AppearanceIndexReader.class) @Min(0) @Max(8) Integer appearanceIndex) {
        public RegisterRequest(String username, String displayName, String password, String role,
                               String organizationName, boolean acceptPrivacy) {
            this(username, displayName, password, role, organizationName, acceptPrivacy, null);
        }
    }
    public record AppearanceRequest(
            @NotBlank String accountId,
            @JsonDeserialize(using = AppearanceIndexReader.class) @NotNull @Min(0) @Max(8) Integer appearanceIndex,
            @JsonDeserialize(using = AppearanceVersionReader.class) @NotNull @Min(0) Long appearanceVersion) {}

    // 仅对装扮字段禁用 Jackson 默认的字符串转换和小数截断，避免写入未选择的造型或误用旧版本。
    public static final class AppearanceIndexReader extends JsonDeserializer<Integer> {
        @Override public Integer deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Integer.class, "请选择有效的装扮");
            }
            return parser.getIntValue();
        }
    }

    public static final class AppearanceVersionReader extends JsonDeserializer<Long> {
        @Override public Long deserialize(JsonParser parser, DeserializationContext context) throws IOException {
            if (!parser.hasToken(JsonToken.VALUE_NUMBER_INT)) {
                return context.reportInputMismatch(Long.class, "装扮版本无效，请刷新页面");
            }
            return parser.getLongValue();
        }
    }

    public record PasswordChangeRequest(@NotBlank String currentPassword,
                                        @NotBlank @Size(min = 8, max = 128) String newPassword) {}
    public record PasswordResetRequest(@NotBlank @Size(min = 8, max = 128) String newPassword) {}
    public record PrivacyConsentRequest(boolean accept) {}
    public record ClassCreateRequest(@NotBlank @Size(max = 80) String name) {}

    public record RosterMember(
            @NotBlank @Size(min = 3, max = 40) String username,
            @NotBlank @Size(max = 40) String displayName,
            @Size(max = 40) String studentNo,
            @NotBlank @Size(min = 6, max = 128) String password) {
        public RosterMember {
            if (studentNo == null) studentNo = "";
        }
    }

    public record RosterImportRequest(@NotNull List<@Valid RosterMember> members) {}

    public record TodoCreateRequest(
            @NotBlank @Size(max = 120) String title,
            @Size(max = 4000) String description,
            @NotBlank String deadline,
            String kind, Boolean notifyClass) {
        public TodoCreateRequest(String title, String description, String deadline, String kind) {
            this(title, description, deadline, kind, true);
        }
        public TodoCreateRequest {
            if (description == null) description = "";
            if (kind == null || kind.isBlank()) kind = "homework";
        }
    }

    public record TodoReminderRequest(@NotBlank String remindAt) {}
    public record AgentRequest(@NotBlank String classId, @Size(min = 2, max = 4000) String text) {}
    public record AgentDraftUpdateRequest(@NotNull JsonNode draft) {}
    public record ManualActivityDraftRequest(@NotBlank String classId, @NotNull JsonNode draft) {}

    public record ActivityCreateRequest(
            @NotBlank String text,
            Boolean notifyClass,
            String classId) {}

    public record RegistrationRequest(@NotBlank String name, @NotBlank String contact,
                                      Map<String, Object> extra, String requestId, String cancellationToken) {}
    public record ActivityMessageRequest(@NotBlank @Size(max = 4000) String content,
                                         @NotBlank @Size(min = 8, max = 80) String requestId) {}
    public record RunInputRequest(@NotNull JsonNode input) {}
    public record TaskUpdateRequest(@NotBlank @Pattern(regexp = "pending|done") String status) {}

    public record KnowledgeDocumentRequest(@NotBlank @Size(max = 500) String source,
                                           @NotBlank @Size(max = 100_000) String content,
                                           Map<String, Object> metadata) {}
    public record KnowledgeSearchRequest(@NotBlank @Size(max = 4000) String query,
                                         @Min(1) @Max(20) Integer topK) {}
}
