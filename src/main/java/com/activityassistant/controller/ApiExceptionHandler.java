package com.activityassistant.controller;

import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.AuthService;
import com.activityassistant.service.LogService;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.ChunkChecksumException;
import com.activityassistant.support.MissingChunksException;
import com.activityassistant.support.PublicErrors;
import com.activityassistant.support.TraceContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.LinkedHashMap;
import java.util.Map;

/** Single browser-facing exception boundary. It standardises Chinese messages and persists diagnostics. */
@RestControllerAdvice
//所有向外抛出的异常进入统一出口，在这里生成中文提示、错误码和错误日志。
public class ApiExceptionHandler {
    private static final Map<String, String> FIELD_NAMES = Map.ofEntries(
            Map.entry("username", "用户名"), Map.entry("password", "密码"),
            Map.entry("display_name", "显示名称"), Map.entry("student_no", "学号"),
            Map.entry("role", "账号角色"), Map.entry("class_id", "班级"),
            Map.entry("text", "活动需求"), Map.entry("q", "搜索内容"));

    private final LogService logs;
    private final AuthService auth;

    public ApiExceptionHandler(LogService logs, AuthService auth) {
        this.logs = logs;
        this.auth = auth;
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException exception, HttpServletRequest request) {
        String message = exception.status().is5xxServerError()
                ? PublicErrors.failure(exception)
                : defaultText(exception.getMessage(), "请求未能完成，请检查后重试");
        return failure(request, exception.status(), code(exception.status()), message, exception,
                exception.status().is5xxServerError(), Map.of());
    }

    @ExceptionHandler(ChunkChecksumException.class)
    ResponseEntity<Map<String, Object>> chunkChecksum(ChunkChecksumException exception,
                                                       HttpServletRequest request) {
        return failure(request, HttpStatus.BAD_REQUEST, "CHUNK_CHECKSUM_MISMATCH",
                defaultText(exception.getMessage(), "文件分片校验失败，请重新上传"),
                exception, false, Map.of(
                        "chunk_index", exception.chunkIndex(),
                        "expected", exception.expected(),
                        "actual", exception.actual()));
    }

    @ExceptionHandler(MissingChunksException.class)
    ResponseEntity<Map<String, Object>> missingChunks(MissingChunksException exception,
                                                       HttpServletRequest request) {
        return failure(request, HttpStatus.CONFLICT, "MISSING_CHUNKS",
                "文件分片不完整，请补传缺失分片后重试", exception, false,
                Map.of("missing", exception.missing()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class,
            MissingServletRequestParameterException.class})
    ResponseEntity<Map<String, Object>> validation(Exception exception, HttpServletRequest request) {
        return failure(request, HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                validationMessage(exception), exception, false, Map.of());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> upload(MaxUploadSizeExceededException exception,
                                                HttpServletRequest request) {
        return failure(request, HttpStatus.PAYLOAD_TOO_LARGE, "UPLOAD_TOO_LARGE",
                "上传文件过大，请压缩文件或选择更小的文件", exception, false, Map.of());
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> invalidJson(Exception exception, HttpServletRequest request) {
        return failure(request, HttpStatus.BAD_REQUEST, "INVALID_JSON",
                "请求数据格式无效，请刷新页面后重试", exception, false, Map.of());
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ResponseEntity<Map<String, Object>> denied(org.springframework.security.access.AccessDeniedException exception,
                                               HttpServletRequest request) {
        return failure(request, HttpStatus.FORBIDDEN, "FORBIDDEN", "没有该组织的操作权限", exception, false, Map.of());
    }

    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    ResponseEntity<Map<String, Object>> badParameter(Exception exception, HttpServletRequest request) {
        return failure(request,HttpStatus.BAD_REQUEST,"BAD_REQUEST","请求参数格式无效",exception,false,Map.of());
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> unexpected(RuntimeException exception, HttpServletRequest request) {
        return failure(request, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                PublicErrors.failure(exception), exception, true, Map.of());
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, Object>> conflict(DataIntegrityViolationException exception,
                                                  HttpServletRequest request) {
        return failure(request, HttpStatus.CONFLICT, "DATA_CONFLICT",
                "数据已存在或与现有记录冲突，请检查后重试", exception, false, Map.of());
    }
    //2. 错误日志保存详细诊断信息
    private ResponseEntity<Map<String, Object>> failure(HttpServletRequest request, HttpStatus status,
                                                         String code, String userMessage,
                                                         Throwable exception, boolean includeDiagnostics,
                                                         Map<String, ?> extra) {
        String traceId = traceId(request);
        AccountPrincipal account = account();
        String organizationId = null;
        try {
            organizationId = account == null ? null : auth.organizationOf(account.id());
        } catch (RuntimeException ignored) {
            // Logging is best effort and must not change the response.
        }
        boolean privateForm = "/auth/workspace/contact".equals(request.getAttribute(
                org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE))
                || String.valueOf(request.getRequestURI()).endsWith("/auth/workspace/contact");
        logs.recordError(traceId, organizationId, account == null ? null : account.id(),
                account == null ? "anonymous" : account.username(), clientIp(request),
                request.getMethod(), request.getRequestURI(), status.value(),
                status.is5xxServerError() ? "ERROR" : "WARN", code, userMessage,
                privateForm || exception == null ? null : exception.getMessage(),
                !privateForm && includeDiagnostics ? exception : null);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("detail", userMessage);
        body.put("code", code);
        body.put("trace_id", traceId);
        body.putAll(extra);
        return ResponseEntity.status(status).body(body);
    }

    private String traceId(HttpServletRequest request) {
        Object value = request.getAttribute(TraceContext.REQUEST_ATTRIBUTE);
        if (value != null) return String.valueOf(value);
        String current = TraceContext.current();
        return current == null ? "unavailable" : current;
    }

    private AccountPrincipal account() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.getPrincipal() instanceof AccountPrincipal principal ? principal : null;
    }

    private String validationMessage(Exception exception) {
        if (exception instanceof MethodArgumentNotValidException invalid) {
            return invalid.getBindingResult().getFieldErrors().stream().findFirst()
                    .map(error -> defaultText(FIELD_NAMES.get(error.getField()), error.getField())
                            + "：" + defaultText(error.getDefaultMessage(), "填写内容无效"))
                    .orElse("请求参数无效，请检查后重试");
        }
        if (exception instanceof MissingServletRequestParameterException missing) {
            return "缺少必要参数：" + defaultText(FIELD_NAMES.get(missing.getParameterName()),
                    missing.getParameterName());
        }
        return defaultText(exception.getMessage(), "请求参数无效，请检查后重试");
    }

    private String code(HttpStatus status) {
        return switch (status) {
            case BAD_REQUEST -> "BAD_REQUEST";
            case UNAUTHORIZED -> "UNAUTHORIZED";
            case FORBIDDEN -> "FORBIDDEN";
            case NOT_FOUND -> "NOT_FOUND";
            case CONFLICT -> "CONFLICT";
            case TOO_MANY_REQUESTS -> "RATE_LIMITED";
            default -> status.is5xxServerError() ? "INTERNAL_ERROR" : "REQUEST_FAILED";
        };
    }

    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",", 2)[0].trim();
        String realIp = request.getHeader("X-Real-IP");
        return realIp == null || realIp.isBlank() ? request.getRemoteAddr() : realIp;
    }

    private String defaultText(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
