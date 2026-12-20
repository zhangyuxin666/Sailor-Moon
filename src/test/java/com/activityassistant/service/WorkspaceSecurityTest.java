package com.activityassistant.service;

import com.activityassistant.security.SessionJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

// 这组单元测试无需真实数据库，分别检验令牌、限流和密钥的边界条件。
class WorkspaceSecurityTest {
    // 先签发可用令牌作为对照，再改变密钥、格式、过期时间或签名，确认失败时不会返回账号。
    @Test void rejectsExpiredMalformedAndWrongKeyTokens() {
        var jwt = new SessionJwt("");
        String valid = jwt.issue("member", Instant.now().plusSeconds(60));
        assertThat(jwt.subject(valid)).contains("member");
        // 换一个随机密钥后即使主体相同也不能通过验签，说明集群节点必须共享签名密钥。
        assertThat(new SessionJwt("").subject(valid)).isEmpty();
        assertThat(jwt.subject("abc.def.ghi")).isEmpty();
        assertThat(jwt.subject(jwt.issue("member", Instant.now().minusSeconds(1)))).isEmpty();
        assertThat(jwt.subject(valid.substring(0,valid.lastIndexOf('.')+1) + "invalid")).isEmpty();
        // 两次签发的 jti 应不同，保证同一用户可以单独撤销其中一台设备。
        assertThat(jwt.issue("member", Instant.now().plusSeconds(60))).isNotEqualTo(valid);
    }

    // 同一来源同时发出四十次尝试。limited 返回 false 才表示获得名额，最终应只放行五次。
    @Test void localThrottleReservesOnlyFiveSlotsAcrossParallelRequests() throws Exception {
        var limiter = new AuthService.LocalLoginWindow();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            // 固定模拟时间排除真实时钟干扰，只测试并发争用下的计数。
            var tasks = java.util.stream.IntStream.range(0,40)
                    .mapToObj(i -> executor.submit(() -> limiter.limited("same",100L))).toList();
            int allowed = 0;
            for (var task : tasks) if (!task.get()) allowed++;
            assertThat(allowed).isEqualTo(5);
        }
        // 首次尝试在第 100 毫秒，到 300100 毫秒恰好满五分钟。验证边界前被拒、边界处重新计数。
        assertThat(limiter.limited("same",300099L)).isTrue();
        assertThat(limiter.limited("same",300100L)).isFalse();
        // 模拟成功登录清除次数，随后可以立即发起新的尝试。
        limiter.clear("same");
        assertThat(limiter.limited("same",300101L)).isFalse();
    }

    // 故意签发缺少 iat 和 jti 的令牌，验证认证时还要检查项目规定的会话声明。
    @Test void rejectsTokensWithoutSessionClaimsEvenWithCorrectSignature() throws Exception {
        byte[] key = new byte[32];
        new java.security.SecureRandom().nextBytes(key);
        var jwt = new SessionJwt(Base64.getEncoder().encodeToString(key));
        var claims = new com.nimbusds.jwt.JWTClaimsSet.Builder().issuer("activity-assistant")
                .subject("user").expirationTime(java.util.Date.from(Instant.now().plusSeconds(90))).build();
        var header = new com.nimbusds.jose.JWSHeader.Builder(com.nimbusds.jose.JWSAlgorithm.HS256)
                .type(com.nimbusds.jose.JOSEObjectType.JWT).build();
        // 使用正确密钥完成签名，排除拒绝原因是密钥不匹配的可能。
        var incomplete = new com.nimbusds.jwt.SignedJWT(header,claims);
        incomplete.sign(new com.nimbusds.jose.crypto.MACSigner(key));
        assertThat(jwt.subject(incomplete.serialize())).isEmpty();
    }

    // 验证两种配置错误。同一密钥即使去掉 Base64 末尾填充也不能复用，过短的配置密文也要拒绝。
    @Test void rejectsEquivalentBase64KeysAndTruncatedCiphertext(@TempDir Path dir) throws Exception {
        String data = SecurityKeys.persistentSecret(dir,"data.key");
        assertThatThrownBy(() -> new SecurityKeys(data,data.replace("=",""),"",null))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new SecurityKeys(data,"ENC(YQ==)","",null))
                .isInstanceOf(IllegalStateException.class);
    }

    // 两个并发任务共用临时目录，模拟两个 Tomcat 在密钥文件不存在时同时启动。
    @Test void simultaneousNodesShareKeys(@TempDir Path dir) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<SecurityKeys> boot = () -> new SecurityKeys("","",dir.toString(),null);
            var left = executor.submit(boot);
            var right = executor.submit(boot);
            var first = left.get();
            var second = right.get();
            // 第一台签发，第二台验签，确认两个实例最终读取了相同的签名密钥。
            String token = first.jwt().issue("test",Instant.now().plusSeconds(60));
            assertThat(second.jwt().subject(token)).contains("test");
            // 跨节点解密验证数据密钥一致。同一值重复加密应产生不同密文，替换账号上下文应导致认证失败。
            String sealed = first.seal("phone:a","13800001234");
            assertThat(second.open("phone:a",sealed)).isEqualTo("13800001234");
            assertThat(first.seal("phone:a","13800001234")).isNotEqualTo(sealed);
            assertThatThrownBy(() -> second.open("phone:b",sealed)).isInstanceOf(IllegalStateException.class);
        }
    }

    // 将签名密钥封装成 ENC 配置，再重新实例化组件，检查恢复后的签名器能否识别原令牌。
    @Test void encryptedSigningConfigurationIsAuthenticated(@TempDir Path dir) throws Exception {
        String dataKey = SecurityKeys.persistentSecret(dir,"data.key");
        String signing = SecurityKeys.persistentSecret(dir,"jwt.key");
        var original = new SecurityKeys(dataKey,signing,"",null);
        String wrapped = original.seal("JWT_SECRET",signing);
        var restored = new SecurityKeys(dataKey,"ENC(" + wrapped + ")","",null);
        assertThat(restored.jwt().subject(original.jwt().issue("id",Instant.now().plusSeconds(60)))).contains("id");
        // 翻转密文中的一个比特，要求 GCM 认证失败，不能带着被篡改的配置继续启动。
        byte[] corrupted = Base64.getDecoder().decode(wrapped);
        corrupted[15] ^= 1;
        String invalid = "ENC(" + Base64.getEncoder().encodeToString(corrupted) + ")";
        assertThatThrownBy(() -> new SecurityKeys(dataKey,invalid,"",null)).isInstanceOf(IllegalStateException.class);
    }
}
