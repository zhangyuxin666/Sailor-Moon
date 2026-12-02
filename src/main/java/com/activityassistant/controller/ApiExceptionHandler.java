// 统一把业务异常和参数错误转换成 HTTP 错误响应。

package com.activityassistant.controller;

import com.activityassistant.support.ApiException;
import com.activityassistant.support.ChunkChecksumException;
import com.activityassistant.support.MissingChunksException;
import com.activityassistant.support.PublicErrors;

import jakarta.validation.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

@RestControllerAdvice
public class ApiExceptionHandler {
    @ExceptionHandler(ApiException.class)
    ResponseEntity<Map<String, String>> api(ApiException exception) {
        return ResponseEntity.status(exception.status()).body(Map.of("detail",
                exception.status().is5xxServerError() ? PublicErrors.failure(exception) : exception.getMessage()));
    }

    @ExceptionHandler(ChunkChecksumException.class)
    ResponseEntity<Map<String, Object>> chunkChecksum(ChunkChecksumException exception) {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of(
                "detail", exception.getMessage(),
                "code", "CHUNK_CHECKSUM_MISMATCH",
                "chunk_index", exception.chunkIndex(),
                "expected", exception.expected(),
                "actual", exception.actual()));
    }

    @ExceptionHandler(MissingChunksException.class)
    ResponseEntity<Map<String, Object>> missingChunks(MissingChunksException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of(
                "detail", exception.getMessage(),
                "code", "MISSING_CHUNKS",
                "missing", exception.missing()));
    }

    @ExceptionHandler({MethodArgumentNotValidException.class, ConstraintViolationException.class,
            MissingServletRequestParameterException.class})
    ResponseEntity<Map<String, String>> validation(Exception exception) {
        String message = exception instanceof MethodArgumentNotValidException invalid
                ? invalid.getBindingResult().getFieldErrors().stream().findFirst()
                    .map(error -> error.getField() + " " + error.getDefaultMessage()).orElse("请求参数无效")
                : exception.getMessage();
        return ResponseEntity.unprocessableEntity().body(Map.of("detail", message == null ? "请求参数无效" : message));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<Map<String, String>> upload(MaxUploadSizeExceededException exception) {
        return ResponseEntity.status(HttpStatus.PAYLOAD_TOO_LARGE).body(Map.of("detail", "上传文件过大"));
    }

    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    ResponseEntity<Map<String, String>> invalidJson(Exception exception) {
        return ResponseEntity.badRequest().body(Map.of("detail", "请求 JSON 格式无效"));
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<Map<String, String>> unexpected(RuntimeException exception) {
        return ResponseEntity.internalServerError().body(Map.of("detail", PublicErrors.failure(exception)));
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<Map<String, String>> conflict(DataIntegrityViolationException exception) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("detail", "数据已存在或违反唯一性约束"));
    }
}
