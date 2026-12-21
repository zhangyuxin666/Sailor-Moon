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
    // 表单字段名映射为中文，参数校验失败时用户可以直接定位输入项。
    private static final Map<String, String> FIELD_NAMES = Map.ofEntries(
            Map.entry("username", "用户名"), Map.entry("password", "密码"),
            Map.entry("newPassword", "新密码"), Map.entry("currentPassword", "当前密码"),
            Map.entry("email", "邮箱地址"), Map.entry("phone", "手机号"),
            Map.entry("display_name", "显示名称"), Map.entry("student_no", "学号"),
            Map.entry("role", "账号角色"), Map.entry("class_id", "班级"),
            Map.entry("text", "活动需求"), Map.entry("q", "搜索内容"));

    private final LogService logs;
    private final AuthService auth;

    // 记录异常需要日志组件和账号服务，后者只用于补充组织上下文。
    public ApiExceptionHandler(LogService logs, AuthService auth) {
        this.logs = logs;
        this.auth = auth;
    }

    // 业务异常沿用原状态码。服务器内部错误输出安全提示，避免把上游地址、凭证或调用栈交给浏览器。
    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, Object>> api(ApiException exception, HttpServletRequest request) {
        String message = exception.status().is5xxServerError()
                ? PublicErrors.failure(exception)
                : defaultText(exception.getMessage(), "请求未能完成，请检查后重试");
        return failure(request, exception.status(), code(exception.status()), message, exception,
                exception.status().is5xxServerError(), Map.of());
    }

    // 分片校验失败时保留分片位置等信息，让客户端只重传出错部分。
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

    // 上传未完成时提供缺失分片信息，便于调用方决定如何续传。
    @ExceptionHandler(MissingChunksException.class)
    ResponseEntity<Map<String, Object>> missingChunks(MissingChunksException exception,
                                                       HttpServletRequest request) {
        return failure(request, HttpStatus.CONFLICT, "MISSING_CHUNKS",
                "文件分片不完整，请补传缺失分片后重试", exception, false,
                Map.of("missing", exception.missing()));
    }

    // Bean Validation 和参数绑定出错时返回字段级提示，此时通常尚未执行控制器的业务方法。
    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class,
            MissingServletRequestParameterException.class})
    ResponseEntity<Map<String, Object>> validation(Exception exception, HttpServletRequest request) {
        return failure(request, HttpStatus.UNPROCESSABLE_ENTITY, "VALIDATION_FAILED",
                validationMessage(exception), exception, false, Map.of());
    }

    // 上传体积超限时拦截请求，避免客户端看到底层容器的异常页面。
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, Object>> upload(MaxUploadSizeExceededException exception,
                                                HttpServletRequest request) {
        return failure(request, HttpStatus.PAYLOAD_TOO_LARGE, "UPLOAD_TOO_LARGE",
                "上传文件过大，请压缩文件或选择更小的文件", exception, false, Map.of());
    }

    // JSON 格式或字段类型无法解析时使用统一提示，响应中不回显请求内容。
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, Object>> invalidJson(Exception exception, HttpServletRequest request) {
        return failure(request, HttpStatus.BAD_REQUEST, "INVALID_JSON",
                "请求数据格式无效，请刷新页面后重试", exception, false, Map.of());
    }

    // 方法权限检查未通过时返回 403 和 FORBIDDEN。前端据此区分无权限与会话已过期。
    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    ResponseEntity<Map<String, Object>> denied(org.springframework.security.access.AccessDeniedException exception,
                                               HttpServletRequest request) {
        return failure(request, HttpStatus.FORBIDDEN, "FORBIDDEN", "没有该组织的操作权限", exception, false, Map.of());
    }

    // URL 参数无法转换为目标类型时返回 400。例如删除字典传入的版本无法解析为 UUID。
    @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
    ResponseEntity<Map<String, Object>> badParameter(Exception exception, HttpServletRequest request) {
        return failure(request,HttpStatus.BAD_REQUEST,"BAD_REQUEST","请求参数格式无效",exception,false,Map.of());
    }

    // 未预料的运行时异常统一映射为 500，诊断信息仅供服务端记录。
    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, Object>> unexpected(RuntimeException exception, HttpServletRequest request) {
        return failure(request, HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                PublicErrors.failure(exception), exception, true, Map.of());
    }

    // 数据库约束拒绝非法写入时返回 409。例如只有新增权限的成员不能用相同状态码覆盖旧字典项。
    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, Object>> conflict(DataIntegrityViolationException exception,
                                                  HttpServletRequest request) {
        return failure(request, HttpStatus.CONFLICT, "DATA_CONFLICT",
                "数据已存在或与现有记录冲突，请检查后重试", exception, false, Map.of());
    }

    // 所有异常在这里统一关联请求 ID、身份和状态码，便于从页面提示追溯到日志。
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
            // 获取组织上下文失败时保留原始请求错误，不能被辅助查询覆盖。
        }
        // 校验异常可能含被拒绝的密码、验证码或联系方式，敏感表单只记录对外提示。
        boolean privateForm = privateForm(String.valueOf(request.getAttribute(
                org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE)))
                || privateForm(String.valueOf(request.getRequestURI()));
        // 分离可见提示与内部诊断，匿名请求也保留追踪号。这里只写错误日志，业务审计由切面负责。
        logs.recordError(traceId, organizationId, account == null ? null : account.id(),
                account == null ? "anonymous" : account.username(), clientIp(request),
                request.getMethod(), request.getRequestURI(), status.value(),
                status.is5xxServerError() ? "ERROR" : "WARN", code, userMessage,
                privateForm || exception == null ? null : exception.getMessage(),
                !privateForm && includeDiagnostics ? exception : null);

        // 前端读取 detail 展示提示，按 code 判断后续操作，排查问题时凭 trace_id 查同一次请求。
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("detail", userMessage);
        body.put("code", code);
        body.put("trace_id", traceId);
        body.putAll(extra);
        return ResponseEntity.status(status).body(body);
    }

    private boolean privateForm(String path) {
        return path.endsWith("/auth/workspace/contact") || path.contains("/auth/password-reset")
                || path.contains("/auth/phone/") || path.contains("/auth/email/")
                || path.contains("/account/login-methods");
    }

    // 优先使用当前请求保存的追踪号，取不到再查看线程上下文。
    private String traceId(HttpServletRequest request) {
        Object value = request.getAttribute(TraceContext.REQUEST_ATTRIBUTE);
        if (value != null) return String.valueOf(value);
        String current = TraceContext.current();
        return current == null ? "unavailable" : current;
    }

    // 仅认可认证过滤器设置的账号主体，匿名访问不能被当作具体账号记录。
    private AccountPrincipal account() {
        var authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null
                && authentication.getPrincipal() instanceof AccountPrincipal principal ? principal : null;
    }

    // 优先提取表单字段错误，其次处理缺少参数等场景，避免直接展示完整异常对象。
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

    // 把 HTTP 状态翻译为前端可稳定判断的业务错误码，减少对中文提示文字的依赖。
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

    // 优先采用代理转发的客户端地址。代理层需要正确处理转发头，此地址不用于证明账号身份。
    private String clientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) return forwarded.split(",", 2)[0].trim();
        String realIp = request.getHeader("X-Real-IP");
        return realIp == null || realIp.isBlank() ? request.getRemoteAddr() : realIp;
    }

    // 缺少可用错误文本时使用默认提示，避免空白提示框。
    private String defaultText(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
