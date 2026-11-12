package com.college.elective.aspect;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSON;
import cn.hutool.json.JSONArray;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import com.college.elective.common.IpUtils;
import com.college.elective.entity.SysLog;
import com.college.elective.security.LoginUser;
import com.college.elective.security.SecurityUtils;
import com.college.elective.service.SysLogService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.reflect.MethodSignature;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 操作日志切面：异步落库，避免影响主流程性能。
 *
 * <p>日志属于长期留存数据，写入前必须脱敏：密码、Token、Secret 等字段一律替换为
 * {@code ******}，异常消息与请求 URI 中的 {@code password=xxx} 形式也会被替换，
 * 避免凭据随操作日志扩散（如微信绑定接口原样序列化带密码的 DTO）。</p>
 */
@Slf4j
@Aspect
@Component
@RequiredArgsConstructor
public class OperationLogAspect {

    /**
     * 脱敏占位符
     */
    private static final String MASK = "******";

    /**
     * 参数字段名命中以下片段即视为敏感字段（忽略大小写与下划线/中划线）
     */
    private static final List<String> SENSITIVE_KEYWORDS = List.of(
            "password", "passwd", "pwd", "secret", "token", "credential",
            "authorization", "cookie", "sessionid", "privatekey",
            "idcard", "idnumber", "bankcard");

    /**
     * 文本中的敏感键值对：password=xxx / "token": "xxx" 等
     */
    private static final Pattern SENSITIVE_TEXT_PATTERN = Pattern.compile(
            "(?i)(password|passwd|pwd|secret|appsecret|token|authorization)"
                    + "\\s*[=:]\\s*(\"[^\"]*\"|'[^']*'|[^&\\s,;}\\]]+)");

    private final SysLogService sysLogService;

    @Around("@annotation(operationLog)")
    public Object around(ProceedingJoinPoint joinPoint, OperationLog operationLog) throws Throwable {
        long start = System.currentTimeMillis();
        boolean success = true;
        String errorMsg = null;

        try {
            return joinPoint.proceed();
        } catch (Throwable throwable) {
            success = false;
            errorMsg = sanitizeText(StrUtil.maxLength(throwable.getMessage(), 900));
            throw throwable;
        } finally {
            try {
                saveLog(joinPoint, operationLog, System.currentTimeMillis() - start, success, errorMsg);
            } catch (Exception e) {
                log.warn("记录操作日志失败", e);
            }
        }
    }

    private void saveLog(ProceedingJoinPoint joinPoint, OperationLog operationLog,
                         long costTime, boolean success, String errorMsg) {
        HttpServletRequest request = currentRequest();
        SysLog sysLog = new SysLog();
        sysLog.setModule(operationLog.module());
        sysLog.setOperation(operationLog.operation());
        sysLog.setCostTime(costTime);
        sysLog.setSuccess(success ? 1 : 0);
        sysLog.setErrorMsg(errorMsg);
        sysLog.setCreateTime(java.time.LocalDateTime.now());

        MethodSignature signature = (MethodSignature) joinPoint.getSignature();
        Method method = signature.getMethod();
        sysLog.setMethod(method.getDeclaringClass().getName() + "#" + method.getName());

        if (request != null) {
            sysLog.setRequestUri(sanitizeText(request.getRequestURI()));
            sysLog.setIp(IpUtils.resolveIp(request));
        }

        Optional<LoginUser> loginUser = SecurityUtils.getLoginUserOptional();
        loginUser.ifPresent(user -> {
            sysLog.setUserId(user.getUserId());
            sysLog.setUsername(user.getUsername());
        });

        if (operationLog.saveParam()) {
            sysLog.setRequestParam(resolveParams(joinPoint.getArgs()));
        }

        sysLogService.saveAsync(sysLog);
    }

    /**
     * 序列化方法参数并脱敏。
     *
     * <p>先转成 JSON 树再递归遮蔽，而不是正则替换字符串：字符串替换无法可靠区分
     * 「字段名」与「字段值」，遇到转义（如密码里的引号）会破坏 JSON，而树形处理
     * 只改键值，结构始终完整。</p>
     */
    private String resolveParams(Object[] args) {
        try {
            Object[] printable = Arrays.stream(args)
                    .map(arg -> arg instanceof MultipartFile file
                            ? "MultipartFile(" + file.getOriginalFilename() + ")"
                            : arg)
                    .toArray();
            JSON json = JSONUtil.parse(printable);
            maskNode(json);
            return StrUtil.maxLength(json.toString(), 2000);
        } catch (Exception e) {
            // 序列化失败时宁可不记录参数，也不要把未脱敏内容写进日志
            return null;
        }
    }

    /**
     * 递归遮蔽 JSON 树中的敏感字段值。
     */
    private void maskNode(Object node) {
        if (node instanceof JSONObject object) {
            for (String key : new ArrayList<>(object.keySet())) {
                if (isSensitiveKey(key)) {
                    object.set(key, MASK);
                } else {
                    maskNode(object.get(key));
                }
            }
        } else if (node instanceof JSONArray array) {
            for (Object item : array) {
                maskNode(item);
            }
        }
    }

    /**
     * 判断字段名是否为敏感字段。
     */
    private boolean isSensitiveKey(String key) {
        if (StrUtil.isBlank(key)) {
            return false;
        }
        String normalized = key.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        return SENSITIVE_KEYWORDS.stream().anyMatch(normalized::contains);
    }

    /**
     * 遮蔽自由文本中的敏感键值对与 Bearer 令牌。
     */
    private String sanitizeText(String text) {
        if (StrUtil.isBlank(text)) {
            return text;
        }
        String masked = SENSITIVE_TEXT_PATTERN.matcher(text)
                .replaceAll("$1=" + MASK);
        return masked.replaceAll("(?i)Bearer\\s+[A-Za-z0-9\\-._~+/]+=*", "Bearer " + MASK);
    }

    private HttpServletRequest currentRequest() {
        ServletRequestAttributes attributes =
                (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        return attributes == null ? null : attributes.getRequest();
    }
}
