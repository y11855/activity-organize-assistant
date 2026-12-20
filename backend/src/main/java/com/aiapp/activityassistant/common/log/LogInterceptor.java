package com.aiapp.activityassistant.common.log;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.config.CachedBodyFilter;
import com.aiapp.activityassistant.entity.SysLog;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 日志采集拦截器：记录每次接口调用的用户、路径、参数、响应、耗时与结果。
 *
 * 注册在 Shiro 过滤器之后、业务方法之前，因此能直接读取 {@link UserContext}。
 * 采集在请求完成时进行，只把日志写入文件，入库由 {@link SysLogFileSyncTask} 定时消费，
 * 任何异常都不会影响主流程。
 *
 * 日志类型归类（每次请求只落一条，避免重复统计）：
 * 登录接口 → login；失败请求 → exception；后台管理 → audit；
 * 写操作 → operation；其余 → api。
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LogInterceptor implements HandlerInterceptor {

    /** 请求属性：请求开始时间 */
    private static final String START_TIME_ATTRIBUTE = "SYS_LOG_START_TIME";
    /** 慢请求阈值（毫秒） */
    private static final long SLOW_THRESHOLD = 1000L;
    /** 不需要采集的静态资源与文档路径 */
    private static final List<String> IGNORED_PREFIXES = List.of(
            "/uploads", "/doc.html", "/v3/", "/swagger", "/webjars", "/favicon", "/druid", "/error", "/ws");
    /**
     * 不需要采集的路径（正则）：聊天收发与媒体上传。
     *
     * 聊天内容涉及用户隐私，虽然会持久化到业务表，但日志表若再记录正文与媒体地址
     * 会形成额外留存，因此这些接口整体跳过采集，避免聊天内容进入 sys_log。
     */
    private static final List<Pattern> IGNORED_PATTERNS = List.of(
            Pattern.compile("^/activities/\\d+/chat/.*$"));
    /** 写操作：额外归类为「操作日志」 */
    private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "DELETE", "PATCH");
    /** 登录相关接口 */
    private static final Set<String> LOGIN_PATHS = Set.of("/auth/login", "/auth/login-by-email-code");
    /** 请求路径首段 → 业务模块中文名 */
    private static final Map<String, String> MODULE_NAMES = Map.ofEntries(
            Map.entry("auth", "认证"),
            Map.entry("activities", "活动"),
            Map.entry("tasks", "任务"),
            Map.entry("questionnaires", "问卷"),
            Map.entry("reminders", "提醒"),
            Map.entry("messages", "消息"),
            Map.entry("admin", "系统管理"),
            Map.entry("logs", "日志中心"),
            Map.entry("dashboard", "数据大屏"),
            Map.entry("files", "文件"),
            Map.entry("behavior", "行为采集"),
            Map.entry("chat", "聊天"));

    /**
     * 精确路径 → 更细的模块名。
     *
     * 路径首段只能区分“活动/问卷”等大模块，无法区分“我的参与”“我的活动”这类页面。
     * 这里把常用页面级接口单独列出，其余路径继续走首段映射兜底。
     */
    private static final Map<String, String> EXACT_MODULE_NAMES = Map.ofEntries(
            Map.entry("/activities/mine", "我的活动"),
            Map.entry("/activities/participated", "我的参与"),
            Map.entry("/questionnaires/published", "报名问卷"),
            Map.entry("/questionnaires/recommended", "为你推荐"),
            Map.entry("/questionnaires/registered", "我报名的"),
            Map.entry("/questionnaires/liked", "我点赞的"),
            Map.entry("/questionnaires/mine", "我发布的"),
            Map.entry("/tasks/mine", "我的任务"),
            Map.entry("/reminders/my", "我的提醒"),
            Map.entry("/messages/unread-count", "未读消息"),
            Map.entry("/logs/overview", "日志概览"),
            Map.entry("/logs/behavior", "行为分析"),
            Map.entry("/logs/recommend", "相关推荐"),
            Map.entry("/dashboard/overview", "数据大屏"),
            Map.entry("/auth/login", "登录"),
            Map.entry("/auth/login-by-email-code", "登录"),
            Map.entry("/auth/captcha", "登录"),
            Map.entry("/auth/current", "登录态"),
            Map.entry("/admin/users", "用户管理"),
            Map.entry("/admin/roles", "角色权限"));

    /**
     * 带路径参数的接口 → 细化模块名，按顺序匹配，越具体越靠前。
     */
    private static final List<Map.Entry<Pattern, String>> REGEX_MODULE_RULES = List.of(
            Map.entry(Pattern.compile("^/activities/\\d+/event-logs$"), "活动动态"),
            Map.entry(Pattern.compile("^/activities/\\d+/files$"), "活动资料"),
            Map.entry(Pattern.compile("^/activities/\\d+/registration$"), "报名看板"),
            Map.entry(Pattern.compile("^/activities/\\d+/generate$"), "AI 策划"),
            Map.entry(Pattern.compile("^/activities/\\d+/(draft|publish|review|confirm-tasks|cancel)$"), "活动策划"),
            Map.entry(Pattern.compile("^/activities/\\d+/messages$"), "活动群聊"),
            Map.entry(Pattern.compile("^/activities/\\d+$"), "活动详情"),
            Map.entry(Pattern.compile("^/questionnaires/\\d+/like$"), "点赞"),
            Map.entry(Pattern.compile("^/questionnaires/\\d+/responses/export$"), "答卷导出"),
            Map.entry(Pattern.compile("^/questionnaires/\\d+/responses$"), "报名答卷"),
            Map.entry(Pattern.compile("^/questionnaires/\\d+/statistics$"), "报名统计"),
            Map.entry(Pattern.compile("^/questionnaires/\\d+/publish$"), "问卷发布"),
            Map.entry(Pattern.compile("^/questionnaires/\\d+/close$"), "问卷截止"),
            Map.entry(Pattern.compile("^/questionnaires/\\d+$"), "问卷详情"),
            Map.entry(Pattern.compile("^/admin/users/.*$"), "用户管理"),
            Map.entry(Pattern.compile("^/admin/roles/.*$"), "角色权限"));

    /** 操作日志专用 logger：由 logback-spring.xml 装配，先落文件再由 Appender 写库 */
    private static final Logger SYS_LOG = LoggerFactory.getLogger("SYS_LOG");

    private final ObjectMapper objectMapper;

    /**
     * 是否信任反向代理传来的 X-Forwarded-For。
     *
     * 未部署在受信代理之后时该请求头可被客户端随意伪造，默认不信任，只取 remoteAddr。
     */
    @Value("${app.trust-proxy:false}")
    private boolean trustProxy;

    /**
     * 记录请求开始时间，供 {@link #afterCompletion} 计算耗时。
     *
     * 始终放行，鉴权由 Shiro 过滤器负责，这里不做任何拦截判断。
     */
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        request.setAttribute(START_TIME_ATTRIBUTE, System.currentTimeMillis());
        return true;
    }

    /**
     * 请求结束时组装并异步落库日志。
     *
     * 响应体由 {@link LogResponseAdvice} 提前暂存、请求体由 {@code CachedBodyFilter} 提前缓存，
     * 因此此处仍能读到完整报文；异常一律吞掉，避免影响已返回的业务响应。
     */
    @Override
    public void afterCompletion(HttpServletRequest request, HttpServletResponse response,
            Object handler, Exception ex) {
        try {
            String path = resolvePath(request);
            if (!isLoggable(request, path)) {
                return;
            }
            SysLog sysLog = buildLog(request, response, handler, path, ex);
            // 只负责落盘：写入 sys-log.log，由 SysLogFileSyncTask 定时消费入库
            String payload = toJson(sysLog);
            if (payload != null) {
                SYS_LOG.info(payload);
            }
        } catch (Exception e) {
            // 旁路逻辑：采集失败只告警，不影响已完成的业务响应；带上异常对象以保留堆栈
            log.warn("采集系统日志失败", e);
        }
    }

    /** 序列化为 JSON，供 Logback Appender 还原成实体；失败返回 null，不影响主流程 */
    private String toJson(SysLog sysLog) {
        try {
            return objectMapper.writeValueAsString(sysLog);
        } catch (Exception e) {
            log.warn("序列化系统日志失败", e);
            return null;
        }
    }

    /** 组装(将信息装入对象)日志实体 */
    private SysLog buildLog(HttpServletRequest request, HttpServletResponse response,
            Object handler, String path, Exception ex) {
        String method = request.getMethod();
        int status = response.getStatus();
        boolean loginRequest = LOGIN_PATHS.contains(path);
        boolean failed = status >= 400 || ex != null;

        SysLog sysLog = new SysLog();
        sysLog.setLogType(resolveLogType(path, method, loginRequest, failed));
        sysLog.setModule(resolveModule(path));
        sysLog.setOperation(resolveOperation(handler, path));
        sysLog.setMethod(method);
        sysLog.setRequestUri(path);
        sysLog.setStatusCode(status);
        sysLog.setDuration(System.currentTimeMillis()
                - (long) request.getAttribute(START_TIME_ATTRIBUTE));
        sysLog.setSuccess(failed ? 0 : 1);
        sysLog.setIp(resolveIp(request));
        sysLog.setClient(LogTextUtils.truncate(request.getHeader("User-Agent"), 255));
        sysLog.setRequestParams(captureParams(request));

        String responseBody = (String) request.getAttribute(LogResponseAdvice.RESPONSE_BODY_ATTRIBUTE);
        sysLog.setResponseBody(LogTextUtils.truncate(responseBody));

        // 用户信息：已登录请求直接取上下文；登录请求从请求体/响应体补充
        sysLog.setUserId(UserContext.getCurrentUserIdOrNull());
        sysLog.setUserName(UserContext.getCurrentUserName());
        if (loginRequest) {
            fillLoginUser(sysLog, request, responseBody);
        }
        // 仅失败请求记录异常信息：优先取抛出的异常，其次取统一返回体中的 message
        sysLog.setErrorMsg(failed ? resolveErrorMsg(ex, responseBody) : null);
        return sysLog;
    }

    /** 日志类型：登录 > 异常 > 审计 > 操作 > 接口 */
    private String resolveLogType(String path, String method, boolean loginRequest, boolean failed) {
        if (loginRequest) {
            return "login";
        }
        if (failed) {
            return "exception";
        }
        if (path.startsWith("/admin") || ("/logs".equals(path) && "DELETE".equals(method))) {
            return "audit";
        }
        if (WRITE_METHODS.contains(method)) {
            return "operation";
        }
        return "api";
    }

    /** 登录日志补充操作人：失败取请求体用户名，成功可取响应体用户 ID */
    private void fillLoginUser(SysLog sysLog, HttpServletRequest request, String responseBody) {
        String requestBody = (String) request.getAttribute(CachedBodyFilter.BODY_CONTENT_ATTRIBUTE);
        if (!StringUtils.hasText(sysLog.getUserName())) {
            String name = readField(requestBody, "username");
            sysLog.setUserName(StringUtils.hasText(name) ? name : readField(requestBody, "email"));
        }
        if (sysLog.getUserId() == null) {
            String id = readNestedField(responseBody, "data", "id");
            if (StringUtils.hasText(id)) {
                try {
                    sysLog.setUserId(Long.valueOf(id));
                } catch (NumberFormatException ignored) {
                    // 响应结构异常时忽略，不影响日志入库
                }
            }
        }
    }

    /** 异常信息：异常对象优先，其次读取响应体 message */
    private String resolveErrorMsg(Exception ex, String responseBody) {
        if (ex != null) {
            return LogTextUtils.truncate(ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage());
        }
        String message = readField(responseBody, "message");
        return StringUtils.hasText(message) ? LogTextUtils.truncate(message) : null;
    }

    /** 请求参数：查询串 + JSON 请求体，脱敏后截断 */
    private String captureParams(HttpServletRequest request) {
        StringBuilder params = new StringBuilder();
        if (StringUtils.hasText(request.getQueryString())) {
            params.append(request.getQueryString());
        }
        String body = (String) request.getAttribute(CachedBodyFilter.BODY_CONTENT_ATTRIBUTE);
        if (StringUtils.hasText(body)) {
            if (params.length() > 0) {
                params.append(" | ");
            }
            params.append(body);
        }
        return LogTextUtils.truncate(LogTextUtils.maskSensitive(params.toString()));
    }

    /** 操作描述：优先用控制器方法名，登录接口给中文说明 */
    private String resolveOperation(Object handler, String path) {
        if ("/auth/login".equals(path)) {
            return "用户登录";
        }
        if ("/auth/login-by-email-code".equals(path)) {
            return "邮箱验证码登录";
        }
        return handler instanceof HandlerMethod handlerMethod ? handlerMethod.getMethod().getName() : null;
    }

    /** 请求路径（去掉 context-path） */
    private String resolvePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        return contextPath.isEmpty() ? uri : uri.substring(contextPath.length());
    }

    /** 是否采集：跳过静态资源、聊天接口、OPTIONS 预检 */
    private boolean isLoggable(HttpServletRequest request, String path) {
        if ("OPTIONS".equalsIgnoreCase(request.getMethod())) {
            return false;
        }
        if (IGNORED_PREFIXES.stream().anyMatch(path::startsWith)) {
            return false;
        }
        return IGNORED_PATTERNS.stream().noneMatch(pattern -> pattern.matcher(path).matches());
    }

    /** 解析业务模块：先精确匹配页面级路径，再匹配带 ID 的接口，最后回退到首段映射 */
    private String resolveModule(String path) {
        // 去掉末尾斜杠，避免 /activities/mine/ 这类路径匹配不到
        String normalized = path.length() > 1 && path.endsWith("/")
                ? path.substring(0, path.length() - 1)
                : path;

        String exact = EXACT_MODULE_NAMES.get(normalized);
        if (exact != null) {
            return exact;
        }
        for (Map.Entry<Pattern, String> rule : REGEX_MODULE_RULES) {
            if (rule.getKey().matcher(normalized).matches()) {
                return rule.getValue();
            }
        }

        String[] segments = normalized.split("/");
        String first = segments.length > 1 ? segments[1] : "";
        return MODULE_NAMES.getOrDefault(first, "其他");
    }

    /** 客户端 IP：仅在显式信任反代时读取转发头，否则用连接地址，避免日志 IP 被伪造 */
    private String resolveIp(HttpServletRequest request) {
        if (trustProxy) {
            String forwarded = request.getHeader("X-Forwarded-For");
            if (StringUtils.hasText(forwarded)) {
                String ip = forwarded.split(",")[0].trim();
                if (!ip.isEmpty()) {
                    return ip;
                }
            }
        }
        return request.getRemoteAddr();
    }

    /** 读取 JSON 顶层字符串字段（解析失败返回 null） */
    private String readField(String json, String field) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(json).path(field);
            return node.isMissingNode() || node.isNull() ? null : node.asText();
        } catch (Exception e) {
            return null;
        }
    }

    /** 读取嵌套 JSON 字符串字段，例如 data.id */
    private String readNestedField(String json, String parent, String field) {
        if (!StringUtils.hasText(json)) {
            return null;
        }
        try {
            JsonNode node = objectMapper.readTree(json).path(parent).path(field);
            return node.isMissingNode() || node.isNull() ? null : node.asText();
        } catch (Exception e) {
            return null;
        }
    }
}
