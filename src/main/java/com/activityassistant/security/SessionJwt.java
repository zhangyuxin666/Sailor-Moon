package com.activityassistant.security;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.*;
import com.nimbusds.jwt.*;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

/** 负责签发与验证 JWT。AuthService 还会查会话表确认令牌未被撤销，二者共同决定登录是否有效。 */
public final class SessionJwt {
    private static final String ISSUER = "activity-assistant";
    private final byte[] secret;

    // 配置项传入的是 Base64 文本。真正参与签名的是解码后的 32 字节密钥。
    public SessionJwt(String key) {
        if (key.isBlank()) {
            // 未配置持久化密钥时生成进程级随机值，重启后旧令牌失效。双节点部署需要共享同一签名密钥。
            secret = new byte[32];
            new SecureRandom().nextBytes(secret);
        } else {
            // 检查解码后的字节数，避免把 Base64 字符数当成密钥长度。
            secret = Base64.getDecoder().decode(key);
            if (secret.length != 32) throw new IllegalArgumentException("JWT_SECRET requires 32 bytes");
        }
    }

    /** 签名保护内容完整性，载荷可被读取。因此仅放身份和时间等声明，不放密码、电话或长期权限快照。 */
    public String issue(String id, Instant expires) {
        // iss 标识签发方，sub 保存账号 ID，iat 与 exp 标识时间边界。随机 jti 区分同一账号同时创建的会话。
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject(id)
                .issueTime(new Date()).expirationTime(Date.from(expires))
                .jwtID(UUID.randomUUID().toString()).build();
        // 固定 HS256 和 JWT 类型。签发端与验证端持有相同的对称密钥。
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
        try {
            // 对头部和载荷计算消息认证码，再序列化成三段字符串，由控制器写入 Cookie。
            jwt.sign(new MACSigner(secret));
            return jwt.serialize();
        } catch (JOSEException ex) {
            // 签名器失败属于服务端异常，不能退回到未签名的登录凭证。
            throw new IllegalStateException(ex);
        }
    }

    /** 返回通过校验的账号 ID。无法确认身份时返回空值，由安全过滤器决定是否需要登录。 */
    public Optional<String> subject(String token) {
        // 限制进入解析器的输入长度，缺少 Cookie 时直接结束。
        if (token == null || token.length() > 2048) return Optional.empty();
        try {
            // 解析只是读取结构。先检查类型和算法，再用本地密钥验签，成功后才使用声明。
            var jwt = SignedJWT.parse(token);
            if (!JOSEObjectType.JWT.equals(jwt.getHeader().getType())
                    || !JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new MACVerifier(secret))) return Optional.empty();
            var claims = jwt.getJWTClaimsSet();
            Instant now = Instant.now();
            // 逐项核对签发者、账号和令牌编号。签发时间最多容许快 30 秒，过期时间必须晚于签发时间且尚未到达。
            // 如果携带 nbf，还必须到达声明的生效时刻。所有判断共用同一个 now。
            if (!ISSUER.equals(claims.getIssuer()) || claims.getSubject() == null || claims.getSubject().isBlank()
                    || claims.getJWTID() == null || claims.getJWTID().isBlank()
                    || claims.getIssueTime() == null || claims.getIssueTime().toInstant().isAfter(now.plusSeconds(30))
                    || claims.getExpirationTime() == null || !claims.getExpirationTime().after(claims.getIssueTime())
                    || !claims.getExpirationTime().toInstant().isAfter(now)
                    || (claims.getNotBeforeTime() != null && claims.getNotBeforeTime().toInstant().isAfter(now)))
                return Optional.empty();
            // 将已验证的主体交给 AuthService，与数据库会话中的账号做最后一次比对。
            return Optional.of(claims.getSubject());
        } catch (java.text.ParseException | JOSEException | IllegalArgumentException ex) {
            // 格式、签名处理或声明解析异常统一按无效凭证处理，避免把底层异常暴露给客户端。
            return Optional.empty();
        }
    }
}
