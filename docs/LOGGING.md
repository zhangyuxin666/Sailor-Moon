# 异常控制、日志与行为分析

## 浏览器入口

管理者登录后打开 `/logs`，侧边栏名称为“日志中心”。页面包含：

- 操作日志：每次业务/API 请求的方法、接口、账号、IP、状态码、耗时、资源、trace ID。
- 错误日志：统一异常处理器生成的中文提示、错误码、技术诊断和堆栈。
- 登录日志：成功和失败登录、账号、IP、浏览器、失败原因。
- 业务审计：已有 `audit_logs` 中的关键管理操作。
- 行为与兴趣：活动浏览、停留、分享点击以及用户兴趣特征，为推荐和图关系分析提供数据。

## 请求与异常

1. `RequestLogFilter` 为每次业务请求生成 `X-Trace-Id`。
2. `TraceContext` 将 trace ID 传给业务审计、登录日志和异常处理。
3. `RequestLogFilter` 在请求结束后写入 `operation_logs`。
4. `ApiExceptionHandler` 统一捕获异常，生成中文安全提示，并写入 `error_logs`。
5. 返回给浏览器的错误 JSON 包含 `detail`、`code` 和 `trace_id`。

## 三类日志表

| 表 | 作用 |
| --- | --- |
| `operation_logs` | 接口操作日志和资源访问轨迹 |
| `error_logs` | 统一异常边界捕获的错误 |
| `login_logs` | 登录成功、失败、IP 和失败原因 |

已有日志表继续复用：

| 表 | 作用 |
| --- | --- |
| `audit_logs` | 关键业务操作审计 |
| `behavior_events` | 用户浏览、停留、分享点击 |
| `user_interest_features` | 用户按活动类别聚合的兴趣特征 |
| `daily_activity_recommendations` | 根据兴趣特征生成的每日推荐 |

## 演示顺序

1. 打开“日志中心”，展示操作、错误、登录和业务审计。
2. 点击“生成演示异常”。
3. 页面自动切到错误日志，并显示同一 trace ID 对应的中文提示和技术诊断。
4. 在搜索框输入该 trace ID，可以看到接口操作、错误和业务审计之间的关联。
5. 打开活动详情产生浏览和停留事件，再在“行为与兴趣”中查看用户、类别和活动之间的关系。

## 主要源码

- `security/RequestLogFilter.java`
- `controller/ApiExceptionHandler.java`
- `controller/LogController.java`
- `service/LogService.java`
- `service/LoginLogService.java`
- `mapper/LogMapper.java`
- `features/dashboard/Logs.tsx`
- `db/migration/V21__observability_logs.sql`
