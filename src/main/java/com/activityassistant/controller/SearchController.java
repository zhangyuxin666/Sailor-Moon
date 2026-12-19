package com.activityassistant.controller;

import com.activityassistant.config.SearchProperties;
import com.activityassistant.integration.ElasticsearchClient;
import com.activityassistant.security.AccountPrincipal;
import com.activityassistant.service.SearchDeepService;
import com.activityassistant.service.SearchIndexService;
import com.activityassistant.service.SearchService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.Map;
/*
Controller 接收请求
* Controller 做三件事：
1. 取得当前账号。
2. 读取 q、mode、size。
3. 调用 SearchService。
Controller 不执行具体搜索。
* */
@RestController
@RequestMapping("/api/search")
public class SearchController {
    private final SearchService search;
    private final SearchIndexService index;
    private final SearchDeepService deep;
    private final ElasticsearchClient elasticsearch;
    private final SearchProperties properties;

    public SearchController(SearchService search, SearchIndexService index, SearchDeepService deep,
                            ElasticsearchClient elasticsearch, SearchProperties properties) {
        this.search = search;
        this.index = index;
        this.deep = deep;
        this.elasticsearch = elasticsearch;
        this.properties = properties;
    }

    @GetMapping
    Map<String, Object> search(Authentication authentication,
                               @RequestParam String q,
                               @RequestParam(defaultValue = "fulltext") String mode,
                               @RequestParam(defaultValue = "10") int size) {
        return search.search(optionalAccount(authentication), q, mode, size);
    }
    //接收请求
    @GetMapping("/suggest")
    Map<String, Object> suggest(Authentication authentication,
                                @RequestParam String q,
                                @RequestParam(defaultValue = "8") int size) {
        return search.suggest(optionalAccount(authentication), q, size);
    }

    @GetMapping("/health")
    Map<String, Object> health() {
        Map<String, Object> result = new LinkedHashMap<>();
        boolean available = elasticsearch.available();
        result.put("enabled", properties.isEnabled());
        result.put("available", available);
        result.put("index", properties.getIndexName());
        result.put("sync_mode", properties.getSyncMode());
        if (available) {
            try {
                elasticsearch.ensureIndex();
                result.put("document_count", elasticsearch.count(properties.getIndexName()));
            } catch (RuntimeException exception) {
                result.put("available", false);
                result.put("document_count", 0);
            }
        } else {
            result.put("document_count", 0);
        }
        return result;
    }

    @PostMapping("/reindex")
    Map<String, Object> reindex(Authentication authentication) {
        AccountPrincipal actor = account(authentication);
        if (!actor.isManager()) throw com.activityassistant.support.ApiException.forbidden("只有管理者可以重建搜索索引");
        return index.reindexAll();
    }

    @GetMapping("/deep/status")
    Map<String, Object> deepStatus(Authentication authentication) {
        return deep.status();
    }

    @PostMapping("/deep/seed")
    ResponseEntity<Map<String, Object>> deepSeed(Authentication authentication,
                                                 @RequestParam(defaultValue = "10000000") int count) {
        Map<String, Object> result = deep.startSeed(account(authentication), count);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(result);
    }

    @GetMapping("/deep")
    Map<String, Object> deepPage(Authentication authentication,
                                 @RequestParam(defaultValue = "4100000") long after,
                                 @RequestParam(defaultValue = "10") int size,
                                 @RequestParam(defaultValue = "") String q) {
        return deep.page(account(authentication), after, q, size);
    }

    private AccountPrincipal account(Authentication authentication) {
        return AuthController.required(authentication);
    }

    private AccountPrincipal optionalAccount(Authentication authentication) {
        if (authentication == null) return null;
        return authentication.getPrincipal() instanceof AccountPrincipal actor ? actor : null;
    }
}
