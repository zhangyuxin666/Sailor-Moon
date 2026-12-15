package com.activityassistant.service;

import com.activityassistant.security.SessionJwt;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.concurrent.*;

import static org.assertj.core.api.Assertions.*;

class WorkspaceSecurityTest {
    @Test void rejectsExpiredMalformedAndWrongKeyTokens() {
        var jwt = new SessionJwt("");
        String valid = jwt.issue("member", Instant.now().plusSeconds(60));
        assertThat(jwt.subject(valid)).contains("member");
        assertThat(new SessionJwt("").subject(valid)).isEmpty();
        assertThat(jwt.subject("abc.def.ghi")).isEmpty();
        assertThat(jwt.subject(jwt.issue("member", Instant.now().minusSeconds(1)))).isEmpty();
        assertThat(jwt.subject(valid.substring(0,valid.lastIndexOf('.')+1) + "invalid")).isEmpty();
        assertThat(jwt.issue("member", Instant.now().plusSeconds(60))).isNotEqualTo(valid);
    }

    @Test void simultaneousNodesShareKeys(@TempDir Path dir) throws Exception {
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            Callable<SecurityKeys> boot = () -> new SecurityKeys("","",dir.toString(),null);
            var left = executor.submit(boot);
            var right = executor.submit(boot);
            var first = left.get();
            var second = right.get();
            String token = first.jwt().issue("test",Instant.now().plusSeconds(60));
            assertThat(second.jwt().subject(token)).contains("test");
            String sealed = first.seal("phone:a","13800001234");
            assertThat(second.open("phone:a",sealed)).isEqualTo("13800001234");
            assertThat(first.seal("phone:a","13800001234")).isNotEqualTo(sealed);
            assertThatThrownBy(() -> second.open("phone:b",sealed)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void encryptedSigningConfigurationIsAuthenticated(@TempDir Path dir) throws Exception {
        String dataKey = SecurityKeys.persistentSecret(dir,"data.key");
        String signing = SecurityKeys.persistentSecret(dir,"jwt.key");
        var original = new SecurityKeys(dataKey,signing,"",null);
        String wrapped = original.seal("JWT_SECRET",signing);
        var restored = new SecurityKeys(dataKey,"ENC(" + wrapped + ")","",null);
        assertThat(restored.jwt().subject(original.jwt().issue("id",Instant.now().plusSeconds(60)))).contains("id");
        byte[] corrupted = Base64.getDecoder().decode(wrapped);
        corrupted[15] ^= 1;
        String invalid = "ENC(" + Base64.getEncoder().encodeToString(corrupted) + ")";
        assertThatThrownBy(() -> new SecurityKeys(dataKey,invalid,"",null)).isInstanceOf(IllegalStateException.class);
    }
}
