// 用 PBKDF2 对密码加盐派生并校验。

package com.activityassistant.security;

import org.springframework.stereotype.Component;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

@Component
public class PasswordHasher {
    // 每次派生使用相同的迭代次数。现有存储格式没有单独保存次数，改变该常量需兼容旧密码。
    private static final int ITERATIONS = 310_000;
    private final SecureRandom random = new SecureRandom();

    // 注册和改密时生成新的 16 字节随机盐。相同密码使用不同盐会得到不同的派生结果。
    public String hash(String password) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        // 存储格式由算法标记、十六进制盐和派生值组成。校验时需要取回盐，不需要保存原密码。
        return "pbkdf2_sha256$" + HexFormat.of().formatHex(salt) + "$" +
                HexFormat.of().formatHex(derive(password, salt));
    }

    // 登录时按原记录拆出盐，使用同一派生算法计算用户本次输入的摘要。
    public boolean verify(String password, String encoded) {
        try {
            String[] parts = encoded.split("\\$", 3);
            if (parts.length != 3 || !"pbkdf2_sha256".equals(parts[0])) return false;
            // expected 来自数据库，actual 来自本次计算。用专门的字节数组比较方法做校验。
            byte[] expected = HexFormat.of().parseHex(parts[2]);
            byte[] actual = derive(password, HexFormat.of().parseHex(parts[1]));
            return MessageDigest.isEqual(actual, expected);
        } catch (RuntimeException exception) {
            // 格式损坏或十六进制解码异常时拒绝本次密码验证。
            return false;
        }
    }

    // PBKDF2 结合密码字符、盐、迭代次数和输出位数计算派生密钥。密码校验只需重新计算。
    private byte[] derive(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, ITERATIONS, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } catch (Exception exception) {
            throw new IllegalStateException("无法计算密码摘要", exception);
        }
    }
}
