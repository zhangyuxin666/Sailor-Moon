// 处理分片上传会话、分片校验、合并结果和文件访问规则。

package com.activityassistant.service;

import com.activityassistant.config.AppProperties;
import com.activityassistant.mapper.FileAssetMapper;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import com.activityassistant.support.ChunkChecksumException;
import com.activityassistant.support.Ids;
import com.activityassistant.support.MissingChunksException;
import com.activityassistant.support.Sha256;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 文件中心：分片上传、断点续传、分片校验、批量上传与下载。
 */
@Service
public class FileService {
    /** 单个文件上限 2 GB。 */
    private static final long MAX_FILE_BYTES = 2L * 1024 * 1024 * 1024;
    private static final int MIN_CHUNK_BYTES = 256 * 1024;
    private static final int MAX_CHUNK_BYTES = 8 * 1024 * 1024;
    private static final int DEFAULT_CHUNK_BYTES = 2 * 1024 * 1024;

    private final FileAssetMapper fileAssets;
    private final StorageService storage;
    private final AppProperties properties;

    public FileService(FileAssetMapper fileAssets, StorageService storage, AppProperties properties) {
        this.fileAssets = fileAssets;
        this.storage = storage;
        this.properties = properties;
    }

    // ------------------------------------------------------------ 分片上传

    public Map<String, Object> init(AccountPrincipal account, String filename, String contentType,
                                    long size, String sha256, Integer requestedChunkSize) {
        if (filename == null || filename.isBlank()) throw ApiException.badRequest("文件名不能为空");
        if (size <= 0) throw ApiException.badRequest("文件大小必须大于 0");
        if (size > MAX_FILE_BYTES) throw ApiException.badRequest("单个文件不能超过 2GB");

        int chunkSize = requestedChunkSize == null ? DEFAULT_CHUNK_BYTES
                : Math.max(MIN_CHUNK_BYTES, Math.min(MAX_CHUNK_BYTES, requestedChunkSize));
        int totalChunks = (int) ((size + chunkSize - 1) / chunkSize);
        String digest = normalizeSha(sha256);

        // 秒传：同一账号下已经存在完全相同的文件，直接复用
        if (digest != null) {
            Map<String, Object> existing = fileAssets.findDuplicate(account.id(), digest, size).orElse(null);
            if (existing != null) {
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("upload_id", null);
                result.put("file_id", existing.get("id"));
                result.put("instant", true);
                result.put("sha256", digest);
                result.put("message", "秒传成功，服务端已存在相同文件");
                return result;
            }
        }

        requireQuota(account, size);

        String id = Ids.shortId();
        String now = Instant.now().toString();
        fileAssets.createUpload(id, account.id(), filename.strip(), normalizeType(contentType), size, chunkSize, totalChunks,
                digest, "uploading", now, now);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("upload_id", id);
        result.put("filename", filename.strip());
        result.put("size", size);
        result.put("chunk_size", chunkSize);
        result.put("total_chunks", totalChunks);
        result.put("uploaded", List.of());
        result.put("instant", false);
        return result;
    }

    public Map<String, Object> status(AccountPrincipal account, String uploadId) {
        Map<String, Object> session = session(account, uploadId);
        List<Integer> uploaded = uploadedIndexes(uploadId);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("upload_id", uploadId);
        result.put("filename", session.get("original_filename"));
        result.put("size", session.get("size_bytes"));
        result.put("chunk_size", session.get("chunk_size"));
        result.put("total_chunks", session.get("total_chunks"));
        result.put("status", session.get("status"));
        result.put("uploaded", uploaded);
        result.put("uploaded_bytes", uploadedSize(uploaded, session));
        return result;
    }

    @Transactional
    public Map<String, Object> putChunk(AccountPrincipal account, String uploadId, int index,
                                        byte[] content, String declaredSha) {
        Map<String, Object> session = lockedSession(account, uploadId);
        if (!"uploading".equals(String.valueOf(session.get("status")))) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "该上传任务已结束，无法继续上传分片");
        }

        long size = ((Number) session.get("size_bytes")).longValue();
        int chunkSize = ((Number) session.get("chunk_size")).intValue();
        int totalChunks = ((Number) session.get("total_chunks")).intValue();
        if (index < 0 || index >= totalChunks) throw ApiException.badRequest("分片序号超出范围");

        // 按分片偏移计算应收字节数，允许最后一片短于标准分片。
        long expectedSize = Math.min(chunkSize, size - (long) index * chunkSize);
        if (content == null || content.length != expectedSize) {
            throw ApiException.badRequest("分片 " + index + " 大小不正确，期望 " + expectedSize + " 字节");
        }

        String actual = Sha256.of(content);
        String expected = normalizeSha(declaredSha);
        if (expected == null) throw ApiException.badRequest("必须提供有效的 X-Chunk-Sha256");
        if (!Sha256.matches(expected, actual)) {
            // 分片损坏：不落盘，直接告诉客户端重传这一片
            throw new ChunkChecksumException(index, declaredSha.strip(), actual);
        }

        storage.writeChunk(uploadId, index, content);
        fileAssets.saveChunk(uploadId, index, content.length, actual, Instant.now().toString());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("index", index);
        result.put("size", content.length);
        result.put("sha256", actual);
        result.put("received", uploadedIndexes(uploadId).size());
        return result;
    }

    @Transactional
    public Map<String, Object> complete(AccountPrincipal account, String uploadId) {
        Map<String, Object> session = lockedSession(account, uploadId);
        // 完成请求重试时返回原文件记录，避免再次合并和创建资产。
        if ("done".equals(session.get("status"))) {
            Map<String, Object> asset = fileAssets.findCompletedAsset(uploadId, account.id()).orElseThrow(() -> ApiException.notFound("上传结果不存在"));
            return Map.of("file_id", asset.get("id"), "filename", asset.get("original_filename"),
                    "size", asset.get("size_bytes"), "sha256", asset.get("sha256"));
        }
        if (!"uploading".equals(session.get("status"))) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "该上传任务已结束");
        }
        int totalChunks = ((Number) session.get("total_chunks")).intValue();

        List<Integer> uploaded = uploadedIndexes(uploadId);
        List<Integer> missing = new ArrayList<>();
        for (int index = 0; index < totalChunks; index++) {
            if (!uploaded.contains(index)) missing.add(index);
        }
        if (!missing.isEmpty()) throw new MissingChunksException(missing);

        int updated = fileAssets.startMerge(Instant.now().toString(), uploadId);
        if (updated != 1) throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "该上传任务已处理");

        String filename = String.valueOf(session.get("original_filename"));
        String key = storageKey(account.id(), filename);
        String digest;
        try {
            // 用分片序号和摘要核对上传状态，识别需要补传的分片。
            Map<Integer, String> checksums = new HashMap<>();
            for (Map<String, Object> row : fileAssets.listChecksums(uploadId)) {
                checksums.put(((Number) row.get("chunk_index")).intValue(), String.valueOf(row.get("sha256")));
            }
            digest = storage.mergeChunks(uploadId, totalChunks, key, checksums);
        } catch (RuntimeException exception) {
            fileAssets.restoreUploading(Instant.now().toString(), uploadId);
            throw exception;
        }

        String expected = (String) session.get("file_sha256");
        if (expected != null && !Sha256.matches(expected, digest)) {
            storage.delete(key);
            fileAssets.markFailed(Instant.now().toString(), uploadId);
            throw new ApiException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,
                    "整文件 SHA-256 校验失败（期望 " + expected.substring(0, 12) + "…，实际 "
                            + digest.substring(0, 12) + "…），请重新上传");
        }

        String fileId = Ids.shortId();
        long size = ((Number) session.get("size_bytes")).longValue();
        fileAssets.insertChunkedAsset(fileId, account.id(), key, filename, session.get("content_type"), size,
                Instant.now().toString(), digest, uploadId);
        fileAssets.markDone(Instant.now().toString(), uploadId);
        // 提交后清理临时分片。如果数据库提交失败，则撤掉合并文件并保留分片供重试。
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { storage.deleteUpload(uploadId); }
                @Override public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) storage.delete(key);
                }
            });
        } else {
            storage.deleteUpload(uploadId);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("file_id", fileId);
        result.put("filename", filename);
        result.put("size", size);
        result.put("sha256", digest);
        return result;
    }

    @Transactional
    public void abort(AccountPrincipal account, String uploadId) {
        Map<String, Object> session = lockedSession(account, uploadId);
        if ("done".equals(session.get("status"))) throw ApiException.badRequest("已完成的文件请从文件列表删除");
        fileAssets.markAborted(Instant.now().toString(), uploadId);
        storage.deleteUpload(uploadId);
    }

    // ------------------------------------------------------------ 批量 / 列表

    public List<Map<String, Object>> batch(AccountPrincipal account, List<MultipartFile> files) {
        if (files.isEmpty() || files.size() > 24) throw ApiException.badRequest("批量上传每次限1到24个文件");
        List<Map<String, Object>> results = new ArrayList<>();
        long limit = (long) properties.uploadMaxMb() * 1024 * 1024;
        for (MultipartFile file : files) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("filename", file.getOriginalFilename());
            item.put("size", file.getSize());
            try {
                if (file.isEmpty()) throw ApiException.badRequest("空文件");
                if (file.getSize() > limit) {
                    throw ApiException.badRequest("单个文件不能超过 " + properties.uploadMaxMb() + "MB");
                }
                requireQuota(account, file.getSize());
                String filename = file.getOriginalFilename();
                String key;
                String digest;
                try (InputStream input = file.getInputStream()) {
                    key = storage.saveStream(input, filename, "files/" + account.id());
                    digest = Sha256.of(storage.pathOf(key));
                }
                String fileId = Ids.shortId();
                fileAssets.insertBatchAsset(fileId, account.id(), key, filename, file.getContentType(), file.getSize(),
                        Instant.now().toString(), digest);
                item.put("ok", true);
                item.put("file_id", fileId);
                item.put("sha256", digest);
            } catch (ApiException exception) {
                item.put("ok", false);
                item.put("error", exception.getMessage());
            } catch (IOException exception) {
                item.put("ok", false);
                item.put("error", "读取上传文件失败");
            }
            results.add(item);
        }
        return results;
    }

    public List<Map<String, Object>> list(AccountPrincipal account) {
        return fileAssets.listAssets(account.id());
    }

    public Map<String, Object> owned(AccountPrincipal account, String fileId) {
        Map<String, Object> asset = fileAssets.findAsset(fileId)
                .orElseThrow(() -> ApiException.notFound("文件不存在"));
        if (!account.isManager() && !account.id().equals(String.valueOf(asset.get("account_id")))) {
            throw ApiException.forbidden("无权访问该文件");
        }
        return asset;
    }

    public Path path(AccountPrincipal account, String fileId) {
        return storage.pathOf(String.valueOf(owned(account, fileId).get("storage_key")));
    }

    @Transactional
    public void delete(AccountPrincipal account, String fileId) {
        Map<String, Object> asset = fileAssets.lockAssetForDeletion(fileId);
        if (asset == null) throw ApiException.notFound("文件不存在");
        if (asset.get("todo_id") != null) throw ApiException.badRequest("该文件已作为作业附件提交，不能从个人文件中删除");
        if (!account.isManager() && !account.id().equals(String.valueOf(asset.get("account_id")))) {
            throw ApiException.forbidden("无权删除该文件");
        }
        storage.delete(String.valueOf(asset.get("storage_key")));
        fileAssets.deleteAsset(fileId);
    }

    // ------------------------------------------------------------ helpers

    private Map<String, Object> session(AccountPrincipal account, String uploadId) {
        Map<String, Object> session = fileAssets.findUpload(uploadId)
                .orElseThrow(() -> ApiException.notFound("上传任务不存在"));
        if (!account.id().equals(String.valueOf(session.get("account_id")))) {
            throw ApiException.forbidden("无权访问该上传任务");
        }
        return session;
    }

    private Map<String, Object> lockedSession(AccountPrincipal account, String uploadId) {
        Map<String, Object> session = fileAssets.lockUpload(uploadId)
                .orElseThrow(() -> ApiException.notFound("上传任务不存在"));
        if (!account.id().equals(String.valueOf(session.get("account_id")))) throw ApiException.forbidden("无权访问该上传任务");
        return session;
    }

    private List<Integer> uploadedIndexes(String uploadId) {
        return fileAssets.listChunkIndexes(uploadId)
                .stream().map(row -> ((Number) row.get("chunk_index")).intValue()).toList();
    }

    private long uploadedSize(List<Integer> uploaded, Map<String, Object> session) {
        long chunkSize = ((Number) session.get("chunk_size")).longValue();
        long size = ((Number) session.get("size_bytes")).longValue();
        long total = 0;
        for (int index : uploaded) {
            total += Math.min(chunkSize, size - (long) index * chunkSize);
        }
        return total;
    }

    private void requireQuota(AccountPrincipal account, long incoming) {
        long used = fileAssets.storageUsed(account.id());
        long quota = (long) properties.userStorageQuotaMb() * 1024 * 1024;
        if (used + incoming > quota) {
            throw ApiException.badRequest("超出个人存储配额（已用 " + used / 1024 / 1024 + "MB，上限 "
                    + properties.userStorageQuotaMb() + "MB）");
        }
    }

    private String storageKey(String accountId, String filename) {
        return "files/" + accountId + "/" + java.util.UUID.randomUUID().toString().replace("-", "") + "_"
                + Path.of(filename).getFileName().toString().replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private String normalizeType(String contentType) {
        if (contentType == null || contentType.isBlank()) return "application/octet-stream";
        return contentType.strip();
    }

    private String normalizeSha(String sha256) {
        if (sha256 == null) return null;
        String value = sha256.strip().toLowerCase();
        if (!value.matches("[0-9a-f]{64}")) throw ApiException.badRequest("SHA-256 格式不正确");
        return value;
    }

    /** 供下载接口做 ETag。 */
    public Map<String, String> downloadHeaders(AccountPrincipal account, String fileId) {
        Map<String, Object> asset = owned(account, fileId);
        Map<String, String> headers = new HashMap<>();
        headers.put("filename", String.valueOf(asset.get("original_filename")));
        headers.put("content_type", normalizeType(asset.get("content_type") == null ? null
                : String.valueOf(asset.get("content_type"))));
        headers.put("sha256", asset.get("sha256") == null ? "" : String.valueOf(asset.get("sha256")));
        return headers;
    }
}
