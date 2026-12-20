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

@Service
public class SecurityKeys {
    private final SecretKeySpec dataKey;
    private final SessionJwt jwt;
    private final JdbcTemplate db;
    private volatile KeyPair formKeys;

    public SecurityKeys(@Value("${DATA_KEY:}") String key, @Value("${JWT_SECRET:}") String signing,
                        @Value("${KEY_DIRECTORY:}") String directory, JdbcTemplate db) throws IOException {
        this.db = db;
        if (!directory.isBlank()) {
            if (key.isBlank()) key = persistentSecret(Path.of(directory), "data.key");
            if (signing.isBlank()) signing = persistentSecret(Path.of(directory), "jwt.key");
        }
        byte[] bytes = Base64.getDecoder().decode(key);
        if (bytes.length != 0 && bytes.length != 32) throw new IllegalArgumentException("DATA_KEY requires 32 bytes");
        dataKey = bytes.length == 0 ? null : new SecretKeySpec(bytes, "AES");
        if (signing.startsWith("ENC(") && signing.endsWith(")"))
            signing = open("JWT_SECRET", signing.substring(4, signing.length()-1));
        if (bytes.length > 0 && MessageDigest.isEqual(bytes, Base64.getDecoder().decode(signing))) throw new IllegalArgumentException("JWT_SECRET and DATA_KEY must differ");
        jwt = new SessionJwt(signing);
    }

    // Publish a fully written file atomically, even on simultaneous first boot.
    static String persistentSecret(Path directory, String name) throws IOException {
        Files.createDirectories(directory);
        Path path = directory.resolve(name);
        if (Files.notExists(path)) {
            Path tmp = Files.createTempFile(directory, "secret-", ".tmp");
            try {
                if (Files.getFileStore(directory).supportsFileAttributeView("posix"))
                    Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
                byte[] random = new byte[32];
                new SecureRandom().nextBytes(random);
                Files.writeString(tmp, Base64.getEncoder().encodeToString(random));
                try {
                    Files.createLink(path, tmp);
                } catch (FileAlreadyExistsException ignored) {
                    // Another node published its key first.
                }
            } finally {
                Files.deleteIfExists(tmp);
            }
        }
        String secret = Files.readString(path).strip();
        if (secret.isEmpty()) throw new IOException("Empty key file " + name);
        return secret;
    }

    public SessionJwt jwt() { return jwt; }
    public boolean configured() { return dataKey != null; }

    public String seal(String context, String value) {
        try {
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, dataKey);
            cipher.updateAAD(context.getBytes(UTF_8));
            byte[] encrypted = cipher.doFinal(value.getBytes(UTF_8));
            return Base64.getEncoder().encodeToString(ByteBuffer.allocate(12 + encrypted.length)
                    .put(cipher.getIV()).put(encrypted).array());
        } catch (GeneralSecurityException ex) {
            throw new IllegalStateException("无法加密", ex);
        }
    }

    public String open(String context, String value) {
        try {
            byte[] encrypted = Base64.getDecoder().decode(value);
            if (encrypted.length < 28) throw new IllegalArgumentException();
            var cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, dataKey, new GCMParameterSpec(128, encrypted, 0, 12));
            cipher.updateAAD(context.getBytes(UTF_8));
            return new String(cipher.doFinal(encrypted, 12, encrypted.length-12), UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw new IllegalStateException("密钥或密文无效");
        }
    }

    // Only the encrypted PKCS#8 key is shared between Tomcat nodes.
    private synchronized KeyPair formKeys(boolean create) throws GeneralSecurityException {
        if (!configured()) throw ApiException.forbidden("尚未配置 DATA_KEY");
        if (formKeys != null) return formKeys;
        String purpose = "contact-v1";
        var rows = db.queryForList("select ciphertext from workspace_keys where purpose=?", String.class, purpose);
        if (rows.isEmpty()) {
            if (!create) throw ApiException.badRequest("请先刷新表单");
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(3072);
            var generated = generator.generateKeyPair();
            String wrapped = seal(purpose, Base64.getEncoder().encodeToString(generated.getPrivate().getEncoded()));
            db.update("insert into workspace_keys values (?,?) on conflict do nothing", purpose, wrapped);
        }
        String wrapped = db.queryForObject("select ciphertext from workspace_keys where purpose=?", String.class, purpose);
        var factory = KeyFactory.getInstance("RSA");
        var secret = (RSAPrivateCrtKey) factory.generatePrivate(new PKCS8EncodedKeySpec(
                Base64.getDecoder().decode(open(purpose, wrapped))));
        var pub = factory.generatePublic(new RSAPublicKeySpec(secret.getModulus(), secret.getPublicExponent()));
        formKeys = new KeyPair(pub, secret);
        return formKeys;
    }

    public String publicKey() throws GeneralSecurityException {
        return Base64.getEncoder().encodeToString(formKeys(true).getPublic().getEncoded());
    }

    public String decrypt(String input, String label) {
        if (input == null || input.length() != 512) throw ApiException.badRequest("密文无效");
        try {
            var cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
            cipher.init(Cipher.DECRYPT_MODE, formKeys(false).getPrivate(), new OAEPParameterSpec(
                    "SHA-256", "MGF1", MGF1ParameterSpec.SHA256, new PSource.PSpecified(label.getBytes(UTF_8))));
            return new String(cipher.doFinal(Base64.getDecoder().decode(input)), UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException ex) {
            throw ApiException.badRequest("密文无效");
        }
    }
}
