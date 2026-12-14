// 查询数据库可用性，为应用就绪检查提供结果。

package com.activityassistant.service;

import com.activityassistant.mapper.DatabaseHealthMapper;
import com.activityassistant.persistence.ReplicaReads;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.support.ApiException;
import org.springframework.stereotype.Service;

import java.util.Map;

@Service
public class DatabaseHealthService {
    private final DatabaseHealthMapper database;
    private final ReplicaReads reads;

    public DatabaseHealthService(DatabaseHealthMapper database, ReplicaReads reads) {
        this.database = database;
        this.reads = reads;
    }

    public void checkReady() {
        database.ping();
    }

    public Map<String, Object> routingStatus(AccountPrincipal account) {
        if (!account.isManager()) {
            throw ApiException.forbidden("只有管理者可以查看数据库分流状态");
        }
        return reads.status();
    }
}
