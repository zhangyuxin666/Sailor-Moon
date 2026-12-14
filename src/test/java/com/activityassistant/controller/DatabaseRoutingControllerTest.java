// 验证数据库分流状态接口的访问限制与响应。

package com.activityassistant.controller;

import com.activityassistant.mapper.DatabaseHealthMapper;
import com.activityassistant.persistence.ReplicaReads;
import com.activityassistant.service.DatabaseHealthService;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.Map;

class DatabaseRoutingControllerTest {
    @Test void membersCannotReadRoutingState() {
        var reads = mock(ReplicaReads.class);
        var member = new AccountPrincipal("a","member","Member","","member","active","",0);
        var controller = new DatabaseRoutingController(new DatabaseHealthService(mock(DatabaseHealthMapper.class), reads));
        assertThatThrownBy(() -> controller.database(new UsernamePasswordAuthenticationToken(member,"")))
                .isInstanceOf(ApiException.class);
        verifyNoInteractions(reads);
    }
    @Test void managerCanReadSafeCounters() {
        var reads = mock(ReplicaReads.class);
        when(reads.status()).thenReturn(Map.of("enabled",true,"replica_queries",2L));
        var manager = new AccountPrincipal("a","manager","Manager","","manager","active","",0);
        assertThat(new DatabaseRoutingController(new DatabaseHealthService(mock(DatabaseHealthMapper.class), reads)).database(new UsernamePasswordAuthenticationToken(manager,"")))
                .containsEntry("enabled",true).containsEntry("replica_queries",2L);
    }
}
