package com.activityassistant.service;

import com.activityassistant.security.SessionJwt;
import com.activityassistant.support.ApiException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import javax.crypto.Cipher;
import javax.crypto.spec.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;
import java.io.IOException;
import java.security.*;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.*;
import java.util.Base64;
import static java.nio.charset.StandardCharsets.UTF_8;

/** 分别管理数据加密密钥、JWT 签名密钥和表单 RSA 密钥对。密钥用途不同，恢复数据库时要保留原数据密钥。 */
@Service
public class SecurityKeys {
    private final SecretKeySpec dataKey;
    private final SessionJwt jwt;
    private final JdbcTemplate db;
    private volatile KeyPair formKeys;

    // Spring 在启动时解析配置，空字符串表示未显式传入。不要把真实密钥打印到日志或提交进仓库。
    public SecurityKeys(@Value("${DATA_KEY:}") String key, @Value("${JWT_SECRET:}") String signing,
                        @Value("${KEY_DIRECTORY:}") String directory, JdbcTemplate db) throws IOException {
        this.db = db;
        // 显式配置优先。配置了共享目录时，只为缺失的密钥读取或创建对应文件，让多个节点使用相同材料。
        if (!directory.isBlank()) {
            if (key.isBlank()) key = persistentSecret(Path.of(directory), "data.key");
            if (signing.isBlank()) signing = persistentSecret(Path.of(directory), "jwt.key");
        }
        // Base64 只是编码。解码后必须有 32 个字节才可作为本项目的 AES-256 密钥；空值表示关闭电话存储。
        byte[] bytes = Base64.getDecoder().decode(key);
        if (bytes.length != 0 && bytes.length != 32) throw new IllegalArgumentException("DATA_KEY requires 32 bytes");
        dataKey = bytes.length == 0 ? null : new SecretKeySpec(bytes, "AES");
        // ENC(...) 包裹的是签名密钥的密文。先用数据密钥和固定上下文解密，之后 JWT 组件才能验签。
        if (signing.startsWith("ENC(") && signing.endsWith(")"))
            signing = open("JWT_SECRET", signing.substring(4, signing.length()-1));
        // 比较实际字节而非文本，防止相同密钥通过不同的 Base64 写法重复使用。
        if (bytes.length > 0 && MessageDigest.isEqual(bytes, Base64.getDecoder().decode(signing))) throw new IllegalArgumentException("JWT_SECRET and DATA_KEY must differ");
        jwt = new SessionJwt(signing);
    }

    // 先写完整临时文件，再用硬链接发布最终文件。两个节点首次同时启动时，只有一个能创建同名链接。
    static String persistentSecret(Path directory, String name) throws IOException {
        Files.createDirectories(directory);
        Path path = directory.resolve(name);
        // 目标已存在时直接读取，避免每次启动换密钥导致已保存的电话无法解密。
        if (Files.notExists(path)) {
            Path tmp = Files.createTempFile(directory, "secret-", ".tmp");
            try {
                // 支持 POSIX 权限时只允许文件所有者读写。其他文件系统需依靠部署目录的访问控制。
                if (Files.getFileStore(directory).supportsFileAttributeView("posix"))
                    Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
                // 使用安全随机数生成独立的 32 字节密钥，Base64 编码便于按文本持久化。
                byte[] random = new byte[32];
                new SecureRandom().nextBytes(random);
                Files.writeString(tmp, Base64.getEncoder().encodeToString(random));
                try {
                    // 硬链接与临时文件指向同一份内容。链接成功后删除临时名称，最终路径依然有效。
                    Files.createLink(path, tmp);
                } catch (FileAlreadyExistsException ignored) {
                    // 另一节点已经发布成功。本节点丢弃自己的候选密钥，统一读取最终文件。
                }
            } finally {
                // 无论哪个节点成功都清除自己的临时文件，减少密钥副本。
                Files.deleteIfExists(tmp);
            }
        }
        // 两个节点都重新读取最终路径。已有空文件说明配置异常，拒绝悄悄换成新密钥。
        String secret = Files.readString(path).strip();
        if (secret.isEmpty()) throw new IOException("Empty key file " + name);
        return secret;
    }

    // 认证服务只取得签发和验签组件，不需要直接访问原始签名密钥。
    public SessionJwt jwt() { return jwt; }
    // 联系电话接口用此状态决定能否提供加密表单。
    public boolean configured() { return dataKey != null; }

    /** AES-GCM 同时加密和认证。context 参与认证但不写入密文，解密方必须能独立构造相同的值。 */
    public String seal(String context, String value) {
        try {
            // 每次加密创建新的 Cipher，由提供方生成本次使用的随机初始化向量 IV。
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, dataKey);
            // 在处理明文前传入附加认证数据 AAD，将密文绑定到具体账号或密钥用途。
            cipher.updateAAD(context.getBytes(UTF_8));
            byte[] encrypted = cipher.doFinal(value.getBytes(UTF_8));
            // 按 12 字节 IV、密文、认证标签的顺序存储。doFinal 的结果已包含标签，整体编码成 Base64 文本。
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + encrypted.length)
                    .put(cipher.getIV()).put(encrypted).array());
        } catch (GeneralSecurityException ex) {
            // 加密失败直接终止保存，不能把明文当作替代值写入数据库。
            throw new IllegalStateException("无法加密", ex);
        }
    }

    /** 还原 seal 的存储布局，只有 GCM 标签验证成功才把内容作为 UTF-8 明文返回。 */
    public String open(String context, String value) {
        try {
            byte[] encrypted = Base64.getDecoder().decode(value);
            // 最短长度由 12 字节 IV 和 16 字节认证标签组成。截断数据无法构造完整参数。
            if (encrypted.length < 28) throw new IllegalArgumentException();
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            // 128 是认证标签的位数。IV 取自开头 12 字节，其余内容交给 doFinal 验证并解密。
            cipher.init(Cipher.DECRYPT_MODE, dataKey, new GCMParameterSpec(128, encrypted, 0, 12));
            cipher.updateAAD(context.getBytes(UTF_8));
            return new String(cipher.doFinal(encrypted, 12, encrypted.length-12), UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            // 错误密钥、错误上下文、密文损坏统一报错，异常消息中不拼接密钥和原文。
            throw new IllegalStateException("密钥或密文无效");
        }
    }

    // 同一进程用同步方法避免重复初始化。节点之间只通过数据库共享经 AES-GCM 加密的 PKCS#8 私钥。
    private synchronized KeyPair formKeys(boolean create) throws GeneralSecurityException {
        // 先确认能保护私钥。已经加载到内存时直接复用，避免每次提交都解析 RSA 大整数。
        if (!configured()) throw ApiException.forbidden("尚未配置 DATA_KEY");
        if (formKeys != null) return formKeys;
        // 用 purpose 区分不同用途的私钥，同时将该值作为加密私钥时的附加认证数据。
        String purpose = "contact-v1";
        var rows = db.queryForList("select ciphertext from workspace_keys where purpose=?", String.class, purpose);
        if (rows.isEmpty()) {
            // 只有读取表单公钥时允许首次生成。解密请求找不到原密钥时要求刷新，不生成无法匹配旧密文的新密钥。
            if (!create) throw ApiException.badRequest("请先刷新表单");
            // 生成 3072 位 RSA 密钥对。私钥编码后再加密，数据库以用途为唯一键处理并发首次写入。
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(3072);
            var generated = generator.generateKeyPair();
            String wrapped = seal(purpose, Base64.getEncoder().encodeToString(generated.getPrivate().getEncoded()));
            db.update("insert into workspace_keys values (?,?) on conflict do nothing", purpose, wrapped);
        }
        // 重新读取数据库最终选中的私钥，确保生成竞争中未写入的节点也使用同一把密钥。
        String wrapped = db.queryForObject("select ciphertext from workspace_keys where purpose=?", String.class, purpose);
        var factory = KeyFactory.getInstance("RSA");
        // 解开私钥后按 PKCS#8 还原，从模数和公开指数推导对应公钥，避免公私钥来自不同节点的候选对。
        var secret = (RSAPrivateCrtKey) factory.generatePrivate(new PKCS8EncodedKeySpec(
                Base64.getDecoder().decode(open(purpose, wrapped))));
        var pub = factory.generatePublic(new RSAPublicKeySpec(secret.getModulus(), secret.getPublicExponent()));
        formKeys = new KeyPair(pub, secret);
        return formKeys;
    }

    // 输出浏览器可按 SPKI 导入的公钥。私钥对象不通过 HTTP 接口传递。
    public String publicKey() throws GeneralSecurityException {
        return Base64.getEncoder().encodeToString(formKeys(true).getPublic().getEncoded());
    }

    /** 解密浏览器提交的 RSA 密文。这里处理传输格式，手机号格式由 WorkspaceAspect 随后检查。 */
    public String decrypt(String input, String label) {
        // RSA-3072 密文固定 384 字节，标准 Base64 编码后是 512 个字符。长度检查只用于快速拒绝错误输入。
        if (input == null || input.length() != 512) throw ApiException.badRequest("密文无效");
        try {
            // OAEP 和掩码生成函数 MGF1 都使用 SHA-256，标签按 UTF-8 编码，必须与浏览器端完全一致。
            var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.DECRYPT_MODE, formKeys(false).getPrivate(), new OAEPParameterSpec(
                    "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, new PSource.PSpecified(label.getBytes(UTF_8))));
            return new String(cipher.doFinal(Base64.getDecoder().decode(input)), UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            // 编码错误、标签不匹配或密文损坏统一返回 400，避免暴露内部解密细节。
            throw ApiException.badRequest("密文无效");
        }
    }
}
